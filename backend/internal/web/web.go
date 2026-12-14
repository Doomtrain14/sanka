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

//go:embed invite.html static/*
var assets embed.FS

var inviteTmpl = template.Must(template.ParseFS(assets, "invite.html"))

type invitePageData struct {
	Token    string
	DeepLink template.URL
}

func RegisterRoutes(r chi.Router) {
	staticSub, err := fs.Sub(assets, "static")
	if err == nil {
		r.Handle("/static/*", http.StripPrefix("/static/", http.FileServer(http.FS(staticSub))))
	}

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
