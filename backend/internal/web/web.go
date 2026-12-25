package web

import (
	"bytes"
	"crypto/sha256"
	"embed"
	"encoding/hex"
	"html/template"
	"io/fs"
	"net/http"
	"net/url"
	"sort"
	"strings"

	"github.com/go-chi/chi/v5"
)

//go:embed landing.html invite.html legal.html static/*
var assets embed.FS

//go:embed admin.html
var rawAdminHTML []byte

var (
	landingTmpl   = template.Must(template.ParseFS(assets, "landing.html"))
	inviteTmpl    = template.Must(template.ParseFS(assets, "invite.html"))
	legalTmpl     = template.Must(template.ParseFS(assets, "legal.html"))
	assetVersion  string
	staticETags   map[string]string
	renderedAdmin []byte
)

func init() {
	staticETags = make(map[string]string)
	overall := sha256.New()
	entries, err := fs.ReadDir(assets, "static")
	if err == nil {
		names := make([]string, 0, len(entries))
		for _, e := range entries {
			if !e.IsDir() {
				names = append(names, e.Name())
			}
		}
		sort.Strings(names)
		for _, name := range names {
			data, readErr := assets.ReadFile("static/" + name)
			if readErr != nil {
				continue
			}
			sum := sha256.Sum256(data)
			short := hex.EncodeToString(sum[:8])
			staticETags["/"+name] = `"` + short + `"`
			overall.Write([]byte(name))
			overall.Write(sum[:])
		}
	}
	total := overall.Sum(nil)
	assetVersion = hex.EncodeToString(total[:6])
	renderedAdmin = bytes.ReplaceAll(rawAdminHTML, []byte("__ASSET_VER__"), []byte(assetVersion))
}

type Options struct {
	SupportEmail string
	AppStoreURL  string
	PlayStoreURL string
}

type landingPageData struct {
	AssetVer             string
	AppStoreURL          string
	AppStoreIsTestFlight bool
	PlayStoreURL         string
	SupportEmail         string
}

type invitePageData struct {
	Token    string
	DeepLink template.URL
	AssetVer string
}

type legalPageData struct {
	Title        string
	Page         string
	SupportEmail string
	AssetVer     string
}

func sanitizeHTTPURL(raw string) string {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return ""
	}
	u, err := url.Parse(trimmed)
	if err != nil || (u.Scheme != "https" && u.Scheme != "http") || strings.TrimSpace(u.Host) == "" {
		return ""
	}
	return u.String()
}

func isTestFlightURL(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil {
		return false
	}
	return strings.EqualFold(u.Hostname(), "testflight.apple.com")
}

func RegisterRoutes(r chi.Router, opts Options) {
	supportEmail := strings.TrimSpace(opts.SupportEmail)
	if supportEmail == "" {
		supportEmail = "support@sanka.app"
	}
	appStoreURL := sanitizeHTTPURL(opts.AppStoreURL)
	playStoreURL := sanitizeHTTPURL(opts.PlayStoreURL)
	staticSub, err := fs.Sub(assets, "static")
	if err == nil {
		fsHandler := http.StripPrefix("/static/", http.FileServer(http.FS(staticSub)))
		r.Handle("/static/*", http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
			relPath := strings.TrimPrefix(req.URL.Path, "/static")
			if etag, ok := staticETags[relPath]; ok {
				w.Header().Set("ETag", etag)
				if req.URL.Query().Get("v") == assetVersion {
					w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
				} else {
					w.Header().Set("Cache-Control", "public, max-age=0, must-revalidate")
				}
				if req.Header.Get("If-None-Match") == etag {
					w.WriteHeader(http.StatusNotModified)
					return
				}
			} else {
				w.Header().Set("Cache-Control", "public, max-age=300, must-revalidate")
			}
			fsHandler.ServeHTTP(w, req)
		}))
	}

	renderLegal := func(page, title string) http.HandlerFunc {
		return func(w http.ResponseWriter, req *http.Request) {
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			w.Header().Set("Cache-Control", "no-store")
			_ = legalTmpl.Execute(w, legalPageData{
				Title:        title,
				Page:         page,
				SupportEmail: supportEmail,
				AssetVer:     assetVersion,
			})
		}
	}
	r.Get("/privacy", renderLegal("privacy", "Privacy Policy"))
	r.Get("/terms", renderLegal("terms", "Terms of Service"))
	r.Get("/support", renderLegal("support", "Support"))

	renderAdmin := func(w http.ResponseWriter, req *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write(renderedAdmin)
	}
	r.Get("/", func(w http.ResponseWriter, req *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_ = landingTmpl.Execute(w, landingPageData{
			AssetVer:             assetVersion,
			AppStoreURL:          appStoreURL,
			AppStoreIsTestFlight: isTestFlightURL(appStoreURL),
			PlayStoreURL:         playStoreURL,
			SupportEmail:         supportEmail,
		})
	})
	r.Get("/admin", renderAdmin)
	r.Get("/admin/", renderAdmin)

	r.Get("/invite/{token}", func(w http.ResponseWriter, req *http.Request) {
		token := strings.TrimSpace(chi.URLParam(req, "token"))
		host := strings.TrimSpace(req.Header.Get("X-Forwarded-Host"))
		if host == "" {
			host = strings.TrimSpace(req.Host)
		}
		scheme := strings.ToLower(strings.TrimSpace(strings.Split(req.Header.Get("X-Forwarded-Proto"), ",")[0]))
		if scheme != "http" && scheme != "https" {
			if req.TLS != nil || !strings.Contains(host, ":") {
				scheme = "https"
			} else {
				scheme = "http"
			}
		}
		serverURL := scheme + "://" + host
		deepLink := "sanka://invite/" + url.PathEscape(token) + "?server=" + url.QueryEscape(serverURL)

		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_ = inviteTmpl.Execute(w, invitePageData{
			Token:    token,
			DeepLink: template.URL(deepLink),
			AssetVer: assetVersion,
		})
	})
}
