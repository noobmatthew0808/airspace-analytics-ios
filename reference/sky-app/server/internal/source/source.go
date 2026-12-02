// Package source fetches aircraft.json from ultrafeeder.
package source

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"time"

	"github.com/ap-andersson/sky-app/server/internal/aircraft"
)

// Source reads one aircraft.json URL.
type Source struct {
	URL    string
	Client *http.Client
}

// New returns a source with a timeout suited to a 1 s poll.
func New(url string) *Source {
	return &Source{URL: url, Client: &http.Client{Timeout: 5 * time.Second}}
}

// Fetch downloads and decodes the current snapshot.
func (s *Source) Fetch(ctx context.Context) (*aircraft.Snapshot, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, s.URL, nil)
	if err != nil {
		return nil, err
	}
	resp, err := s.Client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("%s: %s", s.URL, resp.Status)
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, 64<<20))
	if err != nil {
		return nil, err
	}
	return aircraft.Decode(data)
}
