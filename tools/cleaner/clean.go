package main

import (
	"bufio"
	"bytes"
	"compress/gzip"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net/http"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"time"
)

// Config is what the person filled in. It holds the login, so it is saved only on this computer.
type Config struct {
	Kind      string          `json:"kind"` // "xtream" or "links"
	Server    string          `json:"server"`
	User      string          `json:"user"`
	Pass      string          `json:"pass"`
	List      string          `json:"list"`
	Guide     string          `json:"guide"`
	Countries []string        `json:"countries"`
	Unmarked  bool            `json:"unmarked"` // keep channels that name no country
	Tidy      bool            `json:"tidy"`     // take "US: " off the front of names
	Groups    map[string]bool `json:"groups"`   // groups somebody ticked or cleared by hand
	Token     string          `json:"token"`
}

type channel struct {
	Name, Group, ID, Logo, URL string
	Country                    string
	Lines                      []string // an M3U entry as it came, with the name line first
}

type Group struct {
	Name    string
	Total   int
	Kept    int
	Country string
	Sample  string
	Set     bool
}

type Result struct {
	Channels, Kept             int
	Groups                     []Group
	Programmes, ProgrammesKept int
	GuideChannels, GuideKept   int
	Unmarked                   int
	ids, dropped               map[string]bool
	want                       map[string]bool
}

var client = &http.Client{Timeout: 45 * time.Minute, Transport: &http.Transport{Proxy: http.ProxyFromEnvironment, ResponseHeaderTimeout: 3 * time.Minute, TLSHandshakeTimeout: 20 * time.Second}}

// get opens an address. Its errors never contain the address, which holds the password.
func get(address string) (io.ReadCloser, error) {
	req, err := http.NewRequest("GET", address, nil)
	if err != nil || req.URL.Host == "" || req.URL.Scheme != "http" && req.URL.Scheme != "https" {
		return nil, errors.New("that is not a web address. It should begin with http:// or https://")
	}
	req.Header.Set("User-Agent", "Mozilla/5.0 (Linux) KLIQ")
	res, err := client.Do(req)
	if err != nil {
		var u *url.Error
		if errors.As(err, &u) {
			err = u.Err
		}
		return nil, fmt.Errorf("the provider did not answer (%v)", err)
	}
	if res.StatusCode != 200 {
		res.Body.Close()
		return nil, fmt.Errorf("the provider answered with error %d", res.StatusCode)
	}
	r := bufio.NewReaderSize(res.Body, 1<<16)
	if m, _ := r.Peek(2); len(m) == 2 && m[0] == 0x1f && m[1] == 0x8b {
		z, err := gzip.NewReader(r)
		if err != nil {
			res.Body.Close()
			return nil, errors.New("the file from the provider is damaged")
		}
		return both{z, res.Body}, nil
	}
	return both{r, res.Body}, nil
}

type both struct {
	io.Reader
	io.Closer
}

func (c *Config) base() string {
	s := strings.TrimRight(strings.TrimSpace(c.Server), "/")
	if s != "" && !strings.Contains(s, "://") {
		s = "http://" + s
	}
	return strings.TrimSuffix(s, "/player_api.php")
}
func (c *Config) login() string {
	return "username=" + url.QueryEscape(c.User) + "&password=" + url.QueryEscape(c.Pass)
}
func (c *Config) guideURL() string {
	if c.Kind == "xtream" {
		return c.base() + "/xmltv.php?" + c.login()
	}
	return strings.TrimSpace(c.Guide)
}

// text accepts the numbers some providers send where others send words.
type text string

func (t *text) UnmarshalJSON(b []byte) error {
	var s string
	if json.Unmarshal(b, &s) != nil {
		s = strings.Trim(string(b), `"`)
		if s == "null" || s == "false" {
			s = ""
		}
	}
	*t = text(s)
	return nil
}

func (c *Config) channels(each func(channel) error) error {
	if c.Kind == "xtream" {
		return c.xtream(each)
	}
	if strings.TrimSpace(c.List) == "" {
		return nil
	}
	r, err := get(strings.TrimSpace(c.List))
	if err != nil {
		return fmt.Errorf("Channel list: %w", err)
	}
	defer r.Close()
	return m3u(r, each)
}

func (c *Config) xtream(each func(channel) error) error {
	api := c.base() + "/player_api.php?" + c.login()
	r, err := get(api + "&action=get_live_categories")
	if err != nil {
		return fmt.Errorf("Login: %w", err)
	}
	var cats []struct {
		ID   text `json:"category_id"`
		Name text `json:"category_name"`
	}
	err = json.NewDecoder(r).Decode(&cats)
	r.Close()
	if err != nil {
		return errors.New("the provider did not accept this login")
	}
	names := map[text]string{}
	for _, x := range cats {
		names[x.ID] = string(x.Name)
	}
	if r, err = get(api + "&action=get_live_streams"); err != nil {
		return fmt.Errorf("Channel list: %w", err)
	}
	defer r.Close()
	d := json.NewDecoder(r)
	if t, err := d.Token(); err != nil || t != json.Delim('[') {
		return errors.New("the provider did not accept this login")
	}
	for d.More() {
		var s struct {
			Name text `json:"name"`
			ID   text `json:"stream_id"`
			Icon text `json:"stream_icon"`
			EPG  text `json:"epg_channel_id"`
			Cat  text `json:"category_id"`
		}
		if err := d.Decode(&s); err != nil {
			return errors.New("the channel list broke off before its end")
		}
		u := c.base() + "/live/" + url.PathEscape(c.User) + "/" + url.PathEscape(c.Pass) + "/" + string(s.ID) + ".ts"
		if err := each(channel{Name: string(s.Name), Group: names[s.Cat], ID: string(s.EPG), Logo: string(s.Icon), URL: u}); err != nil {
			return err
		}
	}
	return nil
}

func m3u(r io.Reader, each func(channel) error) error {
	s := bufio.NewScanner(r)
	s.Buffer(make([]byte, 1<<16), 4<<20)
	var c *channel
	found := false
	for s.Scan() {
		line := strings.TrimRight(strings.TrimPrefix(s.Text(), "\ufeff"), "\r ")
		switch {
		case strings.HasPrefix(line, "#EXTINF"):
			attrs, name := splitInfo(line)
			c = &channel{Name: name, Group: attrs["group-title"], ID: attrs["tvg-id"], Country: attrs["tvg-country"], Lines: []string{line}}
		case line == "" || strings.HasPrefix(line, "#EXTM3U"):
		case strings.HasPrefix(line, "#"):
			if c != nil {
				if g, ok := strings.CutPrefix(line, "#EXTGRP:"); ok && c.Group == "" {
					c.Group = strings.TrimSpace(g)
				}
				c.Lines = append(c.Lines, line)
			}
		case c != nil:
			c.URL = line
			found = true
			if err := each(*c); err != nil {
				return err
			}
			c = nil
		}
	}
	if s.Err() != nil {
		return errors.New("the channel list broke off before its end")
	}
	if !found {
		return errors.New("that address did not return a channel list")
	}
	return nil
}

// splitInfo reads the quoted values of an #EXTINF line and the name after the last comma outside quotes.
func splitInfo(line string) (map[string]string, string) {
	m := map[string]string{}
	rest := line
	for {
		i := strings.Index(rest, `="`)
		if i < 0 {
			break
		}
		if c := strings.IndexByte(rest[:i], ','); c >= 0 {
			break // the name has begun
		}
		key := strings.ToLower(rest[strings.LastIndexAny(rest[:i], " \t")+1 : i])
		rest = rest[i+2:]
		j := strings.IndexByte(rest, '"')
		if j < 0 {
			break
		}
		m[key] = rest[:j]
		rest = rest[j+1:]
	}
	if i := strings.IndexByte(rest, ','); i >= 0 {
		return m, strings.TrimSpace(rest[i+1:])
	}
	return m, m["tvg-name"]
}

func (c *Config) keeps(ch *channel, want map[string]bool) bool {
	if on, ok := c.Groups[ch.Group]; ok {
		if !on {
			return false
		}
		return ch.Country == "" || want[ch.Country] || ofGroup(ch.Group) == ch.Country // ticked by hand: keep it unless the channel itself says otherwise
	}
	if ch.Country == "" {
		return c.Unmarked
	}
	return want[ch.Country]
}

func (c *Config) tidy(name string, want map[string]bool) string {
	if !c.Tidy {
		return name
	}
	if code, at := marker(name); code != "" && want[code] && at > 0 {
		if rest := strings.TrimSpace(string([]rune(name)[at:])); rest != "" {
			return rest
		}
	}
	return name
}

// writeList writes the cleaned channel list and gathers what the guide needs to know.
func (c *Config) writeList(w io.Writer) (*Result, error) {
	res := &Result{ids: map[string]bool{}, dropped: map[string]bool{}, want: wanted(c.Countries)}
	groups := map[string]*Group{}
	order := []*Group{}
	out := bufio.NewWriterSize(w, 1<<16)
	err := c.channels(func(ch channel) error {
		ch.Country = detect(ch.Name, ch.Group, ch.ID, ch.Country)
		keep := c.keeps(&ch, res.want)
		g := groups[ch.Group]
		if g == nil {
			_, set := c.Groups[ch.Group]
			g = &Group{Name: ch.Group, Country: ofGroup(ch.Group), Sample: ch.Name, Set: set}
			groups[ch.Group] = g
			order = append(order, g)
		}
		g.Total++
		res.Channels++
		if ch.Country == "" {
			res.Unmarked++
		}
		id := strings.ToLower(strings.TrimSpace(ch.ID))
		if !keep {
			if id != "" {
				res.dropped[id] = true
			}
			return nil
		}
		g.Kept++
		res.Kept++
		if id != "" {
			res.ids[id] = true
		}
		name := c.tidy(ch.Name, res.want)
		if ch.Lines == nil {
			fmt.Fprintf(out, "#EXTINF:-1 tvg-id=\"%s\" tvg-logo=\"%s\" group-title=\"%s\",%s\n", attr(ch.ID), attr(ch.Logo), attr(c.tidy(ch.Group, res.want)), oneLine(name))
		} else {
			if name != ch.Name {
				ch.Lines[0] = strings.TrimSuffix(ch.Lines[0], ch.Name) + name
			}
			for _, l := range ch.Lines {
				out.WriteString(l + "\n")
			}
		}
		_, err := out.WriteString(oneLine(ch.URL) + "\n")
		return err
	})
	if err != nil {
		return nil, err
	}
	for _, g := range order {
		res.Groups = append(res.Groups, *g)
	}
	sort.SliceStable(res.Groups, func(i, j int) bool { return res.Groups[i].Kept > 0 && res.Groups[j].Kept == 0 })
	return res, out.Flush()
}

func attr(s string) string    { return strings.ReplaceAll(oneLine(s), `"`, "'") }
func oneLine(s string) string { return strings.NewReplacer("\n", " ", "\r", " ").Replace(s) }

// writeGuide copies the parts of an XMLTV guide that belong to kept channels. It copies text as it is,
// so nothing a provider wrote is lost, and it never holds more than one programme in memory.
func (c *Config) writeGuide(w io.Writer, r io.Reader, res *Result, now time.Time) error {
	in := bufio.NewReaderSize(r, 1<<20)
	out := bufio.NewWriterSize(w, 1<<18)
	keep := map[string]bool{}
	decided := map[string]bool{}
	decide := func(id, name string) bool {
		key := strings.ToLower(strings.TrimSpace(html.UnescapeString(id)))
		if decided[key] {
			return keep[key]
		}
		decided[key] = true
		ok := res.ids[key]
		if !ok && !res.dropped[key] {
			code := detect(name, "", id, "")
			// With a channel list, only channels in it matter. Others stay when they are clearly from a chosen country.
			ok = res.want[code] || code == "" && c.Unmarked && res.Channels == 0
		}
		keep[key] = ok
		res.GuideChannels++
		if ok {
			res.GuideKept++
		}
		return ok
	}
	oldest := now.Add(-6 * time.Hour)
	seen := map[string]int64{}
	started, tv := false, false
	for {
		tag, body, err := nextElement(in, func(head []byte) {
			if !started {
				started = true
			}
			if bytes.Contains(head, []byte("<tv")) {
				tv = true
			}
			out.Write(head)
		})
		if err == io.EOF {
			break
		}
		if err != nil {
			return err
		}
		switch tag {
		case "channel":
			name := ""
			if i := bytes.Index(body, []byte("<display-name")); i >= 0 {
				b := body[i:]
				if a, z := bytes.IndexByte(b, '>'), bytes.Index(b, []byte("</display-name>")); a >= 0 && z > a {
					name = html.UnescapeString(string(b[a+1 : z]))
				}
			}
			if !decide(xmlAttr(body, "id"), name) {
				continue
			}
			if t := c.tidy(name, res.want); t != name {
				b := bytes.Index(body, []byte("<display-name"))
				a := b + bytes.IndexByte(body[b:], '>') + 1
				z := b + bytes.Index(body[b:], []byte("</display-name>"))
				body = append(append(append([]byte{}, body[:a]...), html.EscapeString(t)...), body[z:]...)
			}
		case "programme":
			res.Programmes++
			id := xmlAttr(body, "channel")
			if !decide(id, "") {
				continue
			}
			if stop, ok := xmlTime(xmlAttr(body, "stop")); ok && stop.Before(oldest) {
				continue
			}
			start, ok := xmlTime(xmlAttr(body, "start"))
			if ok {
				// Joined guides often list the same show twice in a row.
				if seen[id] == start.Unix() {
					continue
				}
				seen[id] = start.Unix()
			}
			res.ProgrammesKept++
		}
		out.Write(body)
		if err := out.WriteByte('\n'); err != nil {
			return err
		}
	}
	if !tv {
		return errors.New("the provider's EPG address did not return a guide")
	}
	out.WriteString("</tv>\n")
	return out.Flush()
}

// nextElement returns the next whole <channel> or <programme>. What comes before the first goes to head.
func nextElement(r *bufio.Reader, head func([]byte)) (string, []byte, error) {
	for {
		t, err := r.ReadBytes('>')
		if err != nil {
			if err == io.EOF {
				return "", nil, io.EOF
			}
			return "", nil, errors.New("the guide broke off before its end")
		}
		i := bytes.LastIndexByte(t, '<')
		if i < 0 {
			continue
		}
		e := t[i:]
		tag := ""
		if bytes.HasPrefix(e, []byte("<programme")) {
			tag = "programme"
		} else if bytes.HasPrefix(e, []byte("<channel")) {
			tag = "channel"
		} else {
			if bytes.HasPrefix(e, []byte("<?xml")) || bytes.HasPrefix(e, []byte("<tv")) {
				head(append(bytes.TrimSpace(e), '\n'))
			}
			continue
		}
		if bytes.HasSuffix(e, []byte("/>")) {
			return tag, e, nil
		}
		body := append([]byte{}, e...)
		end := []byte("</" + tag + ">")
		for !bytes.HasSuffix(body, end) {
			more, err := r.ReadBytes('>')
			if err != nil {
				return "", nil, errors.New("the guide broke off before its end")
			}
			if len(body) > 8<<20 {
				return "", nil, errors.New("the guide is damaged")
			}
			body = append(body, more...)
		}
		return tag, body, nil
	}
}

func xmlAttr(b []byte, name string) string {
	if i := bytes.IndexByte(b, '>'); i >= 0 {
		b = b[:i]
	}
	for from := 0; ; {
		i := bytes.Index(b[from:], []byte(name+"="))
		if i < 0 {
			return ""
		}
		i += from
		v := b[i+len(name)+1:]
		if i > 0 && (b[i-1] == ' ' || b[i-1] == '\n' || b[i-1] == '\t' || b[i-1] == '\r') && len(v) > 1 && (v[0] == '"' || v[0] == '\'') {
			if j := bytes.IndexByte(v[1:], v[0]); j >= 0 {
				return string(v[1 : j+1])
			}
		}
		from = i + 1
	}
}

func xmlTime(s string) (time.Time, bool) {
	s = strings.TrimSpace(s)
	if len(s) < 12 {
		return time.Time{}, false
	}
	digits := strings.IndexFunc(s, func(r rune) bool { return r < '0' || r > '9' })
	if digits < 0 {
		digits = len(s)
	}
	stamp := s[:digits]
	if len(stamp) == 12 {
		stamp += "00"
	}
	t, err := time.Parse("20060102150405", stamp)
	if err != nil {
		return t, false
	}
	if z := strings.TrimSpace(s[digits:]); len(z) == 5 && (z[0] == '+' || z[0] == '-') {
		if n, err := strconv.Atoi(z[1:]); err == nil {
			d := time.Duration(n/100)*time.Hour + time.Duration(n%100)*time.Minute
			if z[0] == '+' {
				d = -d
			}
			t = t.Add(d)
		}
	}
	return t, true
}
