package web

import (
	"net/http"
	"net/http/httptest"
	"regexp"
	"strings"
	"testing"

	"github.com/go-chi/chi/v5"
)

func TestPageAssets(t *testing.T) {
	r := chi.NewRouter()
	RegisterRoutes(r, "help@example.org")
	asset := regexp.MustCompile(`(?:href|src)="(/static/[^"]+)"`)
	for _, path := range []string{"/admin", "/admin/", "/invite/sample", "/privacy", "/terms", "/support"} {
		t.Run(path, func(t *testing.T) {
			page := httptest.NewRecorder()
			r.ServeHTTP(page, httptest.NewRequest(http.MethodGet, path, nil))
			body := page.Body.String()
			if page.Code != http.StatusOK || strings.Contains(body, "ZgotmplZ") {
				t.Fatalf("invalid page response for %s: %d", path, page.Code)
			}
			head, _, ok := strings.Cut(body, "</head>")
			if !ok || !strings.Contains(head, `/static/appearance.js`) || !strings.Contains(head, `/static/web.css`) {
				t.Fatal("page is missing shared appearance assets before first paint")
			}
			if !strings.Contains(head, `maximum-scale=1.0`) || !strings.Contains(head, `user-scalable=no`) {
				t.Errorf("page %s does not disable mobile viewport zoom", path)
			}
			for _, match := range asset.FindAllStringSubmatch(body, -1) {
				if !strings.Contains(match[1], "?v=") {
					t.Errorf("asset URL missing content hash query param: %s", match[1])
				}
				resp := httptest.NewRecorder()
				r.ServeHTTP(resp, httptest.NewRequest(http.MethodGet, match[1], nil))
				if resp.Code != http.StatusOK || resp.Body.Len() == 0 {
					t.Errorf("missing embedded asset: %s", match[1])
				}
				etag := resp.Header().Get("ETag")
				if etag == "" {
					t.Errorf("missing ETag header for %s", match[1])
				} else {
					cond := httptest.NewRequest(http.MethodGet, match[1], nil)
					cond.Header.Set("If-None-Match", etag)
					reval := httptest.NewRecorder()
					r.ServeHTTP(reval, cond)
					if reval.Code != http.StatusNotModified {
						t.Errorf("expected 304 Not Modified for %s, got %d", match[1], reval.Code)
					}
				}
			}
		})
	}
}

func TestInformationNavigation(t *testing.T) {
	r := chi.NewRouter()
	RegisterRoutes(r, "help@example.org")
	for _, path := range []string{"/privacy", "/terms", "/support"} {
		page := httptest.NewRecorder()
		r.ServeHTTP(page, httptest.NewRequest(http.MethodGet, path, nil))
		body := page.Body.String()
		if strings.Count(body, `aria-current="page"`) != 1 || !strings.Contains(body, `href="`+path+`" aria-current="page"`) {
			t.Errorf("navigation does not identify the current page at %s", path)
		}
		if !strings.Contains(body, `href="mailto:help@example.org"`) {
			t.Errorf("missing configured support link at %s", path)
		}
	}
}
