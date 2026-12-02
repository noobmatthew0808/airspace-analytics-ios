// Package routes looks up flight routes (origin and destination airports) by callsign
// from a routeset API such as adsb.im's, the same way tar1090 does in the browser:
// callsigns are batched (up to 100 per request), answers are cached for 6 hours, and
// only one request is in flight at a time.
//
// The adsb.im operator asks clients to use plain HTTP where they can, because TLS
// handshakes are most of the server's load, so the default URL is http.
package routes

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
)

// DefaultURL is adsb.im's routeset endpoint over plain HTTP.
const DefaultURL = "http://adsb.im/api/0/routeset"

const (
	batchMax    = 100                     // callsigns per request
	bundleWait  = 3500 * time.Millisecond // wait this long to bundle fewer than bundleMin callsigns
	bundleMin   = 10
	cacheFor    = 6 * time.Hour    // a route (or "unknown") is asked for again after this
	missingWait = time.Minute      // the API left a callsign out of its answer: ask again after this
	errorWait   = 15 * time.Second // a request failed: wait before the next one
	forgetAfter = time.Hour        // drop cache entries not used for this long once expired
)

type entry struct {
	route    *aircraft.Route // nil: no route known
	next     time.Time       // ask again after this
	lastUsed time.Time
}

type query struct {
	Callsign string   `json:"callsign"`
	Lat      *float64 `json:"lat,omitempty"`
	Lng      *float64 `json:"lng,omitempty"`
}

// Client is a route lookup with a cache. Annotate is called from the poll loop; the
// HTTP requests run in the background.
type Client struct {
	URL       string
	UserAgent string
	HTTP      *http.Client
	MaxSeen   time.Duration // aircraft not heard from for longer are not looked up

	mu       sync.Mutex
	cache    map[string]*entry
	todo     map[string]query // callsigns waiting for a lookup
	inFlight bool
	lastReq  time.Time
	notTill  time.Time // no requests before this (after an error)
	failing  bool
	stats    Stats
}

// Stats is shown on the status page.
type Stats struct {
	Cached    int       `json:"cached"`
	Known     int       `json:"known"` // cached with a route
	Requests  int       `json:"requests"`
	Errors    int       `json:"errors"`
	LastError string    `json:"last_error,omitempty"`
	LastOK    time.Time `json:"last_ok,omitzero"`
}

// New returns a client for url.
func New(url, userAgent string) *Client {
	return &Client{
		URL:       url,
		UserAgent: userAgent,
		HTTP:      &http.Client{Timeout: 15 * time.Second},
		cache:     map[string]*entry{},
		todo:      map[string]query{},
	}
}

// Annotate sets the Route of each aircraft that has one cached, queues lookups for the
// others, and starts a request when one is due. It never blocks on the network: a new
// callsign gets its route on a later poll, a few seconds after it first shows up.
func (c *Client) Annotate(ctx context.Context, now time.Time, as []aircraft.Aircraft) {
	c.mu.Lock()
	defer c.mu.Unlock()
	for i := range as {
		a := &as[i]
		if c.MaxSeen > 0 && a.Seen > c.MaxSeen.Seconds() {
			continue
		}
		cs := Normalize(a.Callsign())
		if cs == "" || strings.EqualFold(strings.ReplaceAll(a.Reg, "-", ""), cs) {
			continue // no callsign, or the registration used as callsign: no route
		}
		e := c.cache[cs]
		if e != nil {
			e.lastUsed = now
			a.Route = e.route
			if now.Before(e.next) {
				continue
			}
		}
		if _, queued := c.todo[cs]; queued {
			continue
		}
		// Like tar1090: send the position so the API can tell whether the route is
		// plausible, and without a position only ask once the aircraft is well received.
		if a.Lat == nil && a.Messages <= 100 {
			continue
		}
		c.todo[cs] = query{Callsign: cs, Lat: a.Lat, Lng: a.Lon}
	}
	c.prune(now)
	c.maybeSend(ctx, now)
}

func (c *Client) prune(now time.Time) {
	for cs, e := range c.cache {
		if now.After(e.next) && now.Sub(e.lastUsed) > forgetAfter {
			delete(c.cache, cs)
		}
	}
}

func (c *Client) maybeSend(ctx context.Context, now time.Time) {
	if c.inFlight || len(c.todo) == 0 || now.Before(c.notTill) {
		return
	}
	if len(c.todo) < bundleMin && now.Sub(c.lastReq) < bundleWait {
		return // wait a little to send more callsigns in one request
	}
	batch := make([]query, 0, min(len(c.todo), batchMax))
	for _, q := range c.todo {
		if len(batch) == batchMax {
			break
		}
		batch = append(batch, q)
	}
	c.inFlight = true
	c.lastReq = now
	c.stats.Requests++
	go c.lookup(ctx, batch)
}

// apiRoute is one element of the routeset answer.
type apiRoute struct {
	Callsign  string `json:"callsign"`
	Plausible *bool  `json:"plausible"`
	Airports  []struct {
		ICAO     string `json:"icao"`
		IATA     string `json:"iata"`
		Name     string `json:"name"`
		Location string `json:"location"`
		Country  string `json:"countryiso2"`
	} `json:"_airports"`
}

func (c *Client) lookup(ctx context.Context, batch []query) {
	routes, err := c.fetch(ctx, batch)
	now := time.Now()

	c.mu.Lock()
	defer c.mu.Unlock()
	c.inFlight = false
	if err != nil {
		c.notTill = now.Add(errorWait)
		c.stats.Errors++
		c.stats.LastError = err.Error()
		if !c.failing && ctx.Err() == nil {
			slog.Warn("route lookup failed, retrying every 15 s", "err", err)
		}
		c.failing = true
		return // the batch stays in todo and is retried
	}
	if c.failing {
		slog.Info("route lookups work again")
	}
	c.failing = false
	c.stats.LastOK, c.stats.LastError = now, ""

	for _, r := range routes {
		if r == nil || r.Callsign == "" {
			continue
		}
		e := &entry{next: now.Add(cacheFor), lastUsed: now}
		if len(r.Airports) > 0 {
			rt := &aircraft.Route{Plausible: r.Plausible == nil || *r.Plausible}
			for _, a := range r.Airports {
				rt.Airports = append(rt.Airports, aircraft.Airport{ICAO: a.ICAO, IATA: a.IATA, Name: a.Name, Location: a.Location, Country: a.Country})
			}
			e.route = rt
		}
		c.cache[r.Callsign] = e
	}
	for _, q := range batch {
		delete(c.todo, q.Callsign)
		if e := c.cache[q.Callsign]; e == nil || now.After(e.next) {
			// Not in the answer: keep what we had (if anything) and ask again later.
			if e == nil {
				e = &entry{lastUsed: now}
				c.cache[q.Callsign] = e
			}
			e.next = now.Add(missingWait)
		}
	}
	c.stats.Cached, c.stats.Known = len(c.cache), 0
	for _, e := range c.cache {
		if e.route != nil {
			c.stats.Known++
		}
	}
}

func (c *Client) fetch(ctx context.Context, batch []query) ([]*apiRoute, error) {
	body, _ := json.Marshal(map[string]any{"planes": batch})
	ctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.URL, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("User-Agent", c.UserAgent)
	resp, err := c.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	data, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("%s: %s", c.URL, resp.Status)
	}
	var routes []*apiRoute
	if err := json.Unmarshal(data, &routes); err != nil {
		return nil, fmt.Errorf("decoding routes: %w", err)
	}
	return routes, nil
}

// Stats returns lookup counters.
func (c *Client) Stats() Stats {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.stats
}

var callsignRe = regexp.MustCompile(`^([A-Z]*)([0-9]*)([A-Z]*)$`)

// Normalize is tar1090's callsign normalisation: upper case, and leading zeros of the
// flight number dropped ("SAS0123" → "SAS123"), so cache keys match the API's.
func Normalize(callsign string) string {
	cs := strings.ToUpper(strings.TrimSpace(callsign))
	m := callsignRe.FindStringSubmatch(cs)
	if m == nil {
		return cs
	}
	num := strings.TrimLeft(m[2], "0")
	if num == "" && m[2] != "" {
		num = "0"
	}
	return m[1] + num + m[3]
}
