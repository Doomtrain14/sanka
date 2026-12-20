package web

import (
	"embed"
	"html/template"
	"io/fs"
	"net/http"
	"net/url"
	"strings"

	"github.com/go-chi/chi/v5"
)

//go:embed invite.html legal.html static/*
var assets embed.FS

//go:embed admin.html
var adminHTML []byte

var inviteTmpl = template.Must(template.ParseFS(assets, "invite.html"))
var legalTmpl = template.Must(template.ParseFS(assets, "legal.html"))

type invitePageData struct {
	Token    string
	DeepLink template.URL
}

type legalPageData struct {
	Title        string
	Page         string
	SupportEmail string
}

func RegisterRoutes(r chi.Router, supportEmail string) {
	if strings.TrimSpace(supportEmail) == "" {
		supportEmail = "support@sanka.app"
	}
	staticSub, err := fs.Sub(assets, "static")
	if err == nil {
		fsHandler := http.StripPrefix("/static/", http.FileServer(http.FS(staticSub)))
		r.Handle("/static/*", http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
			w.Header().Set("Cache-Control", "public, max-age=604800")
			fsHandler.ServeHTTP(w, req)
		}))
	}

	renderLegal := func(page, title string) http.HandlerFunc {
		return func(w http.ResponseWriter, req *http.Request) {
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			_ = legalTmpl.Execute(w, legalPageData{
				Title:        title,
				Page:         page,
				SupportEmail: supportEmail,
			})
		}
	}
	r.Get("/privacy", renderLegal("privacy", "Privacy Policy"))
	r.Get("/terms", renderLegal("terms", "Terms of Service"))
	r.Get("/support", renderLegal("support", "Support"))

	renderAdmin := func(w http.ResponseWriter, req *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write(adminHTML)
	}
	r.Get("/", func(w http.ResponseWriter, req *http.Request) {
		http.Redirect(w, req, "/admin", http.StatusFound)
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
		_ = inviteTmpl.Execute(w, invitePageData{
			Token:    token,
			DeepLink: template.URL(deepLink),
		})
	})
}
