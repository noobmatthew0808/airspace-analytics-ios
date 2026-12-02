package api

import (
	"strings"
	"testing"
)

func TestStatusPageAndGuard(t *testing.T) {
	h, _ := newKeyServer(t, KeyLimits{})
	cases := []struct {
		method, path, body string
		code               int
		want               string
	}{
		{"GET", "/", "", 200, "sky-alert"},
		{"GET", "/api/status", "", 200, `"rules_enabled"`},
		{"GET", "/rules", "", 404, ""},
		{"GET", "/api/rules", "", 404, ""},
		{"GET", "/api/v1/nope", "", 404, "no such endpoint"},
	}
	for _, c := range cases {
		rec := kdo(t, h, call{c.method, c.path, c.body, false, ""})
		if rec.Code != c.code || !strings.Contains(rec.Body.String(), c.want) {
			t.Errorf("%s %s: got %d %q, want %d containing %q", c.method, c.path, rec.Code, rec.Body.String(), c.code, c.want)
		}
	}
	// Writes must be JSON, so other web pages can't post to the API.
	req := kdo(t, h, call{"POST", "/api/v1/k/" + keyA + "/rules", "", false, ""})
	if req.Code != 415 {
		t.Errorf("POST without JSON content type: %d", req.Code)
	}
}
