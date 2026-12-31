package main

import (
	"bytes"
	"compress/gzip"
	"encoding/xml"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

var base = time.Now().UTC().Truncate(time.Hour)

func show(id string, hours int, title string) string {
	f := func(t time.Time) string { return t.Format("20060102150405 +0000") }
	return fmt.Sprintf("<programme start=\"%s\" stop=\"%s\" channel=\"%s\">\n<title lang=\"en\">%s</title><desc>a &amp; b &gt; c</desc>\n</programme>\n", f(base.Add(time.Duration(hours)*time.Hour)), f(base.Add(time.Duration(hours+1)*time.Hour)), id, title)
}

func provider(t *testing.T) *httptest.Server {
	guide := `<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE tv SYSTEM "xmltv.dtd"><tv generator-info-name="x">
<channel id="ESPN.us"><display-name>US: ESPN</display-name></channel><channel id="cbc.ca"><display-name>CA | CBC &amp; Co</display-name><icon src="x"/></channel>
<channel id="TF1.fr"><display-name>FR: TF1</display-name></channel><channel id="plain"><display-name>Weather</display-name></channel>
<channel id="other"><display-name>Mystery</display-name></channel><channel id="abc.us"><display-name>ABC</display-name></channel>` +
		show("ESPN.us", 0, "Game") + show("ESPN.us", 0, "Game again") + show("ESPN.us", -30, "Old") + show("cbc.ca", 0, "News") + show("TF1.fr", 0, "Journal") + show("plain", 0, "Rain") + show("other", 0, "?") + show("abc.us", 1, "Later") + "</tv>"
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/list" {
			io.WriteString(w, "\ufeff#EXTM3U\r\n#EXTINF:-1 tvg-id=\"ESPN.us\" group-title=\"US, Sports\",US: ESPN, the one\r\n#EXTVLCOPT:http-user-agent=X\r\nhttp://p/1\r\n#EXTINF:-1 group-title=\"FR\",TF1\nhttp://p/2\n#EXTINF:-1,Plain\n#EXTGRP:Mixed\nhttp://p/3\n")
			return
		}
		if r.URL.Path == "/broken" {
			w.Header().Set("Content-Length", "99999")
			io.WriteString(w, guide)
			return
		}
		if r.URL.Query().Get("username") != "me" || r.URL.Query().Get("password") != "p&ss" {
			io.WriteString(w, `{"user_info":{"auth":0}}`)
			return
		}
		switch r.URL.Query().Get("action") {
		case "get_live_categories":
			io.WriteString(w, `[{"category_id":"1","category_name":"US| SPORTS"},{"category_id":2,"category_name":"FR| GENERAL"},{"category_id":"3","category_name":"General"}]`)
		case "get_live_streams":
			io.WriteString(w, `[{"name":"US: ESPN","stream_id":11,"epg_channel_id":"espn.us","category_id":"1","stream_icon":null},{"name":"CA| CBC","stream_id":"12","epg_channel_id":"cbc.ca","category_id":"3"},{"name":"TF1","stream_id":13,"epg_channel_id":null,"category_id":2},{"name":"TF1 HD","stream_id":14,"epg_channel_id":"TF1.fr","category_id":"2"},{"name":"Weather","stream_id":15,"epg_channel_id":"plain","category_id":"3"}]`)
		default:
			z := gzip.NewWriter(w)
			io.WriteString(z, guide)
			z.Close()
		}
	}))
	t.Cleanup(s.Close)
	return s
}

func start(t *testing.T, c Config) (*app, *httptest.Server) {
	a, err := load(t.TempDir(), "8787")
	if err != nil {
		t.Fatal(err)
	}
	c.Token = a.cfg.Token
	if c.Countries == nil {
		c.Countries = []string{"US", "CA"}
	}
	a.cfg = c
	a.refresh()
	s := httptest.NewServer(a.routes())
	t.Cleanup(s.Close)
	return a, s
}

func fetch(t *testing.T, address string) string {
	r, err := http.Get(address)
	if err != nil {
		t.Fatal(err)
	}
	defer r.Body.Close()
	b, _ := io.ReadAll(r.Body)
	if r.StatusCode != 200 {
		return r.Status
	}
	return string(b)
}

func has(t *testing.T, text string, yes, no []string) {
	t.Helper()
	for _, w := range yes {
		if !strings.Contains(text, w) {
			t.Errorf("missing %q in\n%s", w, text)
		}
	}
	for _, w := range no {
		if strings.Contains(text, w) {
			t.Errorf("should not hold %q:\n%s", w, text)
		}
	}
}

func TestXtream(t *testing.T) {
	p := provider(t)
	a, s := start(t, Config{Kind: "xtream", Server: p.URL + "/", User: "me", Pass: "p&ss", Unmarked: true, Tidy: true})
	if a.err != "" {
		t.Fatal(a.err)
	}
	list := fetch(t, s.URL+"/"+a.cfg.Token+"/list.m3u")
	has(t, list, []string{"#EXTM3U x-tvg-url=\"" + s.URL, ",ESPN\n", ",CBC\n", ",Weather\n", "/live/me/p&ss/11.ts"}, []string{"TF1"})
	guide := fetch(t, s.URL+"/"+a.cfg.Token+"/epg.xml")
	has(t, guide, []string{"<?xml", "<tv generator", ">ESPN<", ">CBC &amp; Co<", "Game", "News", "Rain", "Later", "a &amp; b &gt; c", "</tv>"}, []string{"TF1", "Journal", "Mystery", "Game again", "Old", "DOCTYPE"})
	if err := xml.Unmarshal([]byte(guide), new(struct{})); err != nil {
		t.Error("the cleaned guide is not valid XML:", err)
	}
	r, _ := http.Get(s.URL + "/" + a.cfg.Token + "/epg.xml.gz")
	z, err := gzip.NewReader(r.Body)
	if err != nil {
		t.Fatal(err)
	}
	b, _ := io.ReadAll(z)
	if string(b) != guide {
		t.Error("the packed guide differs")
	}
	if a.res.Kept != 3 || a.res.Channels != 5 || a.res.ProgrammesKept != 4 {
		t.Errorf("%+v", a.res)
	}
	a.cfg.Unmarked = false
	a.refresh()
	has(t, fetch(t, s.URL+"/"+a.cfg.Token+"/list.m3u"), []string{",ESPN\n", ",CBC\n"}, []string{"Weather"})
	has(t, fetch(t, s.URL+"/"+a.cfg.Token+"/epg.xml"), []string{"Game"}, []string{"Rain"})
	a.cfg.Groups = map[string]bool{"FR| GENERAL": true, "US| SPORTS": false}
	a.refresh()
	has(t, fetch(t, s.URL+"/"+a.cfg.Token+"/epg.xml"), []string{"Journal"}, []string{"Game"})
}

func TestLinks(t *testing.T) {
	p := provider(t)
	a, s := start(t, Config{Kind: "links", List: p.URL + "/list", Guide: p.URL + "/x?username=me&password=p%26ss", Unmarked: true})
	list := fetch(t, s.URL+"/"+a.cfg.Token+"/list.m3u")
	has(t, list, []string{"US: ESPN, the one\n#EXTVLCOPT:http-user-agent=X\nhttp://p/1\n", ",Plain\n"}, []string{"TF1", "\r"})
	a.cfg.List = ""
	a.cfg.Unmarked = false
	a.refresh()
	has(t, fetch(t, s.URL+"/"+a.cfg.Token+"/epg.xml"), []string{"US: ESPN", "News", "Later"}, []string{"Journal", "Rain", "Mystery"})
}

func TestKeepsTheLastGoodFiles(t *testing.T) {
	p := provider(t)
	a, s := start(t, Config{Kind: "xtream", Server: p.URL, User: "me", Pass: "p&ss"})
	before := fetch(t, s.URL+"/"+a.cfg.Token+"/epg.xml")
	a.cfg.Pass = "secret-wrong"
	a.refresh()
	has(t, a.err, []string{"did not accept this login"}, []string{"secret"})
	a.cfg = Config{Kind: "links", Guide: p.URL + "/broken", Countries: []string{"US"}, Token: a.cfg.Token}
	a.refresh()
	has(t, a.err, []string{"broke off"}, nil)
	a.cfg.Guide = "http://127.0.0.1:1/x?password=secret"
	a.refresh()
	has(t, a.err, []string{"did not answer"}, []string{"secret"})
	if fetch(t, s.URL+"/"+a.cfg.Token+"/epg.xml") != before {
		t.Error("a failed refresh changed the guide")
	}
	if left, _ := os.ReadDir(a.dir); len(left) != 3 {
		t.Error("files left behind:", left)
	}
}

func TestOnlyThisComputerSeesTheSettings(t *testing.T) {
	p := provider(t)
	a, s := start(t, Config{Kind: "xtream", Server: p.URL, User: "me", Pass: "p&ss-hidden"})
	page := fetch(t, s.URL+"/")
	has(t, page, []string{"KLIQ Cleaner"}, []string{"p&ss-hidden", "p&amp;ss-hidden"})
	if got := fetch(t, s.URL+"/wrongtoken/list.m3u"); !strings.HasPrefix(got, "404") {
		t.Error(got)
	}
	try := func(remote, host, origin, method string) int {
		r := httptest.NewRequest(method, "/", strings.NewReader("user=x"))
		if method == "POST" {
			r = httptest.NewRequest(method, "/save", strings.NewReader("user=x"))
			r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
			r.Header.Set("Origin", origin)
		}
		r.RemoteAddr, r.Host = remote, host
		w := httptest.NewRecorder()
		a.routes().ServeHTTP(w, r)
		return w.Code
	}
	for _, c := range []struct {
		remote, host, origin, method string
		want                         int
	}{{"192.168.1.9:5", "192.168.1.2:8787", "", "GET", 403}, {"127.0.0.1:5", "evil.example", "", "GET", 403}, {"127.0.0.1:5", "localhost:8787", "https://evil.example", "POST", 403}, {"127.0.0.1:5", "localhost:8787", "", "POST", 403}, {"127.0.0.1:5", "localhost:8787", "http://localhost:8787", "POST", 303}} {
		if got := try(c.remote, c.host, c.origin, c.method); got != c.want {
			t.Errorf("%+v gave %d", c, got)
		}
	}
	if a.cfg.User != "x" || a.cfg.Pass != "" {
		t.Error("a different user must not inherit the saved password")
	}
	if i, _ := os.Stat(a.path("settings.json")); i.Mode().Perm() != 0o600 {
		t.Error("settings can be read by others", i.Mode())
	}
}

func TestSpeed(t *testing.T) {
	var b bytes.Buffer
	b.WriteString("<tv>")
	for i := 0; i < 5000; i++ {
		fmt.Fprintf(&b, "<channel id=\"c%d.%s\"><display-name>C %d</display-name></channel>", i, []string{"us", "fr"}[i%2], i)
	}
	for i := 0; i < 5000; i++ {
		id := fmt.Sprintf("c%d.%s", i, []string{"us", "fr"}[i%2])
		for h := 0; h < 100; h++ {
			b.WriteString(show(id, h, "Show"))
		}
	}
	c := Config{Countries: []string{"US"}}
	res := &Result{want: wanted(c.Countries)}
	from := time.Now()
	if err := c.writeGuide(io.Discard, &b, res, time.Now()); err != nil {
		t.Fatal(err)
	}
	t.Logf("%d entries in %v", res.Programmes, time.Since(from))
	if res.ProgrammesKept != 250000 || time.Since(from) > 20*time.Second {
		t.Errorf("kept %d in %v", res.ProgrammesKept, time.Since(from))
	}
}
