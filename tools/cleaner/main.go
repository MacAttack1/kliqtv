// KLIQ Cleaner takes a provider's channel list and EPG, keeps the chosen countries, and offers both as
// links to the devices at home. It runs on one computer and sends the login only to the provider.
package main

import (
	"compress/gzip"
	"crypto/rand"
	_ "embed"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"html/template"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
)

//go:embed page.html
var pageHTML string

var version = "1.0"

const every = 8 * time.Hour

type app struct {
	dir  string
	port string

	mu      sync.Mutex // guards what follows
	cfg     Config
	res     *Result
	working bool
	again   bool
	err     string
	when    time.Time
}

func main() {
	port := flag.String("port", "8787", "the port the links use")
	dir := flag.String("data", "", "where the settings and cleaned files are kept")
	quiet := flag.Bool("no-browser", false, "do not open the page")
	flag.Parse()
	if *dir == "" {
		base, err := os.UserConfigDir()
		if err != nil {
			base = "."
		}
		*dir = filepath.Join(base, "KLIQ Cleaner")
	}
	page := "http://localhost:" + *port
	l, err := net.Listen("tcp", ":"+*port)
	if err != nil {
		// Started twice: the first one is still serving, so only show its page.
		if r, e := http.Get(page + "/hello"); e == nil {
			r.Body.Close()
			if r.Header.Get("X-Kliq") != "" {
				open(page)
				return
			}
		}
		stop("Port " + *port + " is used by another program. Close it, or start this one with -port 8788.")
	}
	a, err := load(*dir, *port)
	if err != nil {
		stop("The settings could not be saved in " + *dir + ": " + err.Error())
	}
	go func() {
		for {
			a.refresh()
			time.Sleep(every)
		}
	}()
	fmt.Println("KLIQ Cleaner is running. Keep this window open.\n\nSet it up at " + page)
	if !*quiet {
		open(page)
	}
	server := &http.Server{Handler: a.routes(), ReadHeaderTimeout: 10 * time.Second}
	stop(server.Serve(l).Error())
}

func stop(why string) {
	fmt.Println(why)
	if runtime.GOOS == "windows" {
		fmt.Println("\nPress Enter to close.")
		fmt.Scanln()
	}
	os.Exit(1)
}

func open(page string) {
	switch runtime.GOOS {
	case "windows":
		exec.Command("rundll32", "url.dll,FileProtocolHandler", page).Start()
	case "darwin":
		exec.Command("open", page).Start()
	default:
		exec.Command("xdg-open", page).Start()
	}
}

func load(dir, port string) (*app, error) {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	a := &app{dir: dir, port: port, cfg: Config{Kind: "xtream", Countries: []string{"US", "CA"}, Unmarked: true, Tidy: true}}
	if b, err := os.ReadFile(a.path("settings.json")); err == nil {
		json.Unmarshal(b, &a.cfg)
	}
	if a.cfg.Token == "" {
		// Short, because somebody types it with a remote. Only the home network can reach it.
		const letters = "abcdefghjkmnpqrstuvwxyz23456789"
		b := make([]byte, 8)
		rand.Read(b)
		for i := range b {
			b[i] = letters[int(b[i])%len(letters)]
		}
		a.cfg.Token = string(b)
	}
	return a, a.save()
}

func (a *app) path(name string) string { return filepath.Join(a.dir, name) }
func (a *app) save() error {
	b, _ := json.MarshalIndent(a.cfg, "", " ")
	return replace(a.path("settings.json"), func(w io.Writer) error { _, err := w.Write(b); return err })
}

// replace writes a file beside the old one and swaps them, so a failure leaves the old one in place.
func replace(path string, write func(io.Writer) error) error {
	f, err := os.CreateTemp(filepath.Dir(path), "new-*") // readable by this user only
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	if err = write(f); err == nil {
		err = f.Sync()
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err != nil {
		return err
	}
	return os.Rename(f.Name(), path)
}

func (c *Config) ready() bool {
	if c.Kind == "xtream" {
		return c.Server != "" && c.User != "" && c.Pass != ""
	}
	return strings.TrimSpace(c.List) != "" || strings.TrimSpace(c.Guide) != ""
}

// refresh fetches and cleans both files. A change made while it runs starts it once more.
func (a *app) refresh() {
	a.mu.Lock()
	if !a.cfg.ready() {
		a.mu.Unlock()
		return
	}
	if a.working {
		a.again = true
		a.mu.Unlock()
		return
	}
	a.working = true
	a.mu.Unlock()
	for {
		a.mu.Lock()
		a.again = false
		cfg := a.cfg
		cfg.Groups = map[string]bool{}
		for k, v := range a.cfg.Groups {
			cfg.Groups[k] = v
		}
		a.mu.Unlock()
		res, err := a.clean(&cfg)
		a.mu.Lock()
		if res != nil {
			a.res = res
		}
		a.err = ""
		if err != nil {
			a.err = err.Error()
			fmt.Println(time.Now().Format("15:04"), "Problem:", a.err)
		} else {
			a.when = time.Now()
			fmt.Printf("%s Kept %d of %d channels and %d of %d EPG entries.\n", a.when.Format("15:04"), res.Kept, res.Channels, res.ProgrammesKept, res.Programmes)
		}
		if !a.again {
			a.working = false
			a.mu.Unlock()
			return
		}
		a.mu.Unlock()
	}
}

func (a *app) clean(cfg *Config) (*Result, error) {
	var res *Result
	if err := replace(a.path("list.m3u"), func(w io.Writer) (err error) { res, err = cfg.writeList(w); return }); err != nil {
		return nil, err
	}
	a.mu.Lock()
	a.res = &Result{Channels: res.Channels, Kept: res.Kept, Unmarked: res.Unmarked, Groups: res.Groups} // the groups can be looked at while the EPG loads
	a.mu.Unlock()
	if cfg.guideURL() == "" {
		return res, errors.New("EPG: no EPG address was given, so there is only a cleaned channel list")
	}
	err := replace(a.path("epg.xml.gz"), func(w io.Writer) error {
		r, err := get(cfg.guideURL())
		if err != nil {
			return err
		}
		defer r.Close()
		z, _ := gzip.NewWriterLevel(w, gzip.BestSpeed)
		if err := cfg.writeGuide(z, r, res, time.Now()); err != nil {
			return err
		}
		return z.Close()
	})
	if err != nil {
		return res, fmt.Errorf("EPG: %w", err)
	}
	return res, nil
}

func (a *app) routes() http.Handler {
	m := http.NewServeMux()
	m.HandleFunc("GET /hello", func(w http.ResponseWriter, r *http.Request) { w.Header().Set("X-Kliq", version) })
	m.HandleFunc("GET /{token}/{file}", a.file)
	m.HandleFunc("GET /{$}", a.own(a.page))
	m.HandleFunc("POST /save", a.own(a.change))
	m.HandleFunc("POST /groups", a.own(a.groups))
	m.HandleFunc("POST /refresh", a.own(func(w http.ResponseWriter, r *http.Request) {
		go a.refresh()
		time.Sleep(150 * time.Millisecond)
		back(w, r)
	}))
	return m
}

func back(w http.ResponseWriter, r *http.Request) { http.Redirect(w, r, "/", http.StatusSeeOther) }

// own lets only this computer in, and only from this page: other sites in the same browser could send forms too.
func (a *app) own(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		ip, _, _ := net.SplitHostPort(r.RemoteAddr)
		host := r.Host
		if h, _, err := net.SplitHostPort(host); err == nil {
			host = h
		}
		if p := net.ParseIP(ip); p == nil || !p.IsLoopback() || host != "localhost" && host != "127.0.0.1" {
			http.Error(w, "Open this page on the computer that runs KLIQ Cleaner.", http.StatusForbidden)
			return
		}
		if r.Method == "POST" {
			if o := r.Header.Get("Origin"); o != "http://"+r.Host {
				http.Error(w, "Please use the KLIQ Cleaner page.", http.StatusForbidden)
				return
			}
		}
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'")
		next(w, r)
	}
}

func (a *app) file(w http.ResponseWriter, r *http.Request) {
	a.mu.Lock()
	token := a.cfg.Token
	a.mu.Unlock()
	if r.PathValue("token") != token {
		http.NotFound(w, r)
		return
	}
	wait := func() {
		w.Header().Set("Retry-After", "60")
		http.Error(w, "Not ready yet. Open KLIQ Cleaner on the computer.", http.StatusServiceUnavailable)
	}
	switch r.PathValue("file") {
	case "epg.xml.gz":
		if _, err := os.Stat(a.path("epg.xml.gz")); err != nil {
			wait()
			return
		}
		w.Header().Set("Content-Type", "application/gzip")
		http.ServeFile(w, r, a.path("epg.xml.gz"))
	case "epg.xml":
		f, err := os.Open(a.path("epg.xml.gz"))
		if err != nil {
			wait()
			return
		}
		defer f.Close()
		w.Header().Set("Content-Type", "application/xml")
		if strings.Contains(r.Header.Get("Accept-Encoding"), "gzip") {
			w.Header().Set("Content-Encoding", "gzip")
			io.Copy(w, f)
		} else if z, err := gzip.NewReader(f); err == nil {
			io.Copy(w, z)
		}
	case "list.m3u":
		f, err := os.Open(a.path("list.m3u"))
		if err != nil {
			wait()
			return
		}
		defer f.Close()
		w.Header().Set("Content-Type", "audio/x-mpegurl")
		fmt.Fprintf(w, "#EXTM3U x-tvg-url=\"http://%s/%s/epg.xml.gz\"\n", r.Host, token)
		io.Copy(w, f)
	default:
		http.NotFound(w, r)
	}
}

func (a *app) change(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, 1<<20)
	r.ParseForm()
	a.mu.Lock()
	old := a.cfg
	c := &a.cfg
	c.Kind = "xtream"
	if r.Form.Get("kind") == "links" {
		c.Kind = "links"
	}
	c.Server, c.User = strings.TrimSpace(r.Form.Get("server")), strings.TrimSpace(r.Form.Get("user"))
	// Saved secrets are not sent back to the page, so an empty box means no change, unless the login is another one.
	if p := r.Form.Get("pass"); p != "" || c.Server != old.Server || c.User != old.User {
		c.Pass = p
	}
	for _, f := range []struct {
		to   *string
		name string
	}{{&c.List, "list"}, {&c.Guide, "guide"}} {
		if v := strings.TrimSpace(r.Form.Get(f.name)); v != "" {
			*f.to = v
		} else if r.Form.Get("forget-"+f.name) != "" {
			*f.to = ""
		}
	}
	c.Countries = nil
	for _, v := range r.Form["country"] {
		if codes[v] {
			c.Countries = append(c.Countries, v)
		}
	}
	c.Unmarked, c.Tidy = r.Form.Get("unmarked") != "", r.Form.Get("tidy") != ""
	if c.Kind != old.Kind || c.Server != old.Server || c.List != old.List {
		c.Groups = nil // they belong to the other provider
		a.res = nil
	}
	err := a.save()
	if err != nil {
		a.err = "The settings could not be saved: " + err.Error()
	}
	a.mu.Unlock()
	if err == nil {
		go a.refresh()
		time.Sleep(150 * time.Millisecond)
	}
	back(w, r)
}

func (a *app) groups(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, 8<<20)
	r.ParseForm()
	on := map[string]bool{}
	for _, g := range r.Form["on"] {
		on[g] = true
	}
	a.mu.Lock()
	if a.cfg.Groups == nil {
		a.cfg.Groups = map[string]bool{}
	}
	if a.res != nil {
		for _, g := range a.res.Groups {
			// Only what was changed by hand is remembered. The rest goes on following the countries.
			if on[g.Name] != (g.Kept > 0) {
				a.cfg.Groups[g.Name] = on[g.Name]
			}
		}
	}
	if r.Form.Get("reset") != "" {
		a.cfg.Groups = nil
	}
	a.save()
	a.mu.Unlock()
	go a.refresh()
	time.Sleep(150 * time.Millisecond)
	back(w, r)
}

// address is this computer's address on the home network.
func address() string {
	if c, err := net.Dial("udp4", "192.0.2.1:9"); err == nil { // sends nothing, only asks which way it would go
		defer c.Close()
		return c.LocalAddr().(*net.UDPAddr).IP.String()
	}
	return "localhost"
}

var page = template.Must(template.New("page").Funcs(template.FuncMap{
	"n": func(n int) string {
		s := fmt.Sprint(n)
		for i := len(s) - 3; i > 0; i -= 3 {
			s = s[:i] + "," + s[i:]
		}
		return s
	},
}).Parse(pageHTML))

func (a *app) page(w http.ResponseWriter, r *http.Request) {
	a.mu.Lock()
	defer a.mu.Unlock()
	chosen := map[string]bool{}
	for _, c := range a.cfg.Countries {
		chosen[c] = true
	}
	type pick struct {
		country
		On bool
	}
	var first, rest []pick
	for _, c := range countries {
		p := pick{c, chosen[c.Code]}
		if p.On || c.Code == "US" || c.Code == "CA" {
			first = append(first, p)
		} else {
			rest = append(rest, p)
		}
	}
	has := func(name string) bool { _, err := os.Stat(a.path(name)); return err == nil }
	link := "http://" + address() + ":" + a.port + "/" + a.cfg.Token
	page.Execute(w, map[string]any{
		"C": a.cfg, "R": a.res, "Working": a.working, "Err": a.err, "When": a.when, "First": first, "Rest": rest, "Link": link, "HasList": has("list.m3u") && (a.cfg.Kind == "xtream" || a.cfg.List != ""), "HasGuide": has("epg.xml.gz") && a.cfg.guideURL() != "",
		"HasPass": a.cfg.Pass != "", "HasListURL": a.cfg.List != "", "HasGuideURL": a.cfg.Guide != "", "Ready": a.cfg.ready(), "Version": version,
	})
}
