package main

import (
	_ "embed"
	"sort"
	"strings"
	"unicode"
)

// The same rules KLIQ TV uses, from core/.../category/Categories.kt. Keep the two alike: country_test.go holds the app's own cases.

//go:embed countries.txt
var countryData string

type country struct{ Code, Name string }

var (
	countries    []country
	codes        = map[string]bool{}
	countryNames []country // lower-case names, longest first
)

func set(s string) map[string]bool {
	m := map[string]bool{}
	for _, w := range strings.Fields(s) {
		m[w] = true
	}
	return m
}

var (
	aliases      = pairs("UK GB USA US ENG GB CAN CA AUS AU GER DE FRA FR ESP ES ITA IT MEX MX BRA BR IND IN PRT PT NED NL NLD NL POL PL TUR TR ROU RO SWE SE NOR NO DNK DK FIN FI GRE GR GRC GR IRL IE ALB AL CZE CZ HUN HU ARG AR RUS RU UKR UA PAK PK HRV HR CRO HR SRB RS BEL BE AUT AT KSA SA UAE AE JPN JP KOR KR")
	notCountries = set("TV SD LA")
	domains      = set("TV SD IO FM CC WS TO TK AI")
	plain        = set("FR DE ES UK GB US USA CA PT NL PL TR RO GR RU SE DK FI CZ HU BG HR RS BR MX IE CH AR UA PK FRA GER ESP ITA TUR POL SWE BRA MEX")
	notAtEnd     = set("US USA CA PT SE CH AR")
	usStates     = set("CA DE IN GA AL AR CO MA MD ME MN MO MS MT NC NE PA SC TN VA ID IL KY AZ")
	arab         = set("AE SA EG IQ JO KW LB LY MA OM PS QA SD SY TN YE BH DZ")
	balkan       = set("RS HR BA ME MK SI XK")
	nordic       = set("SE NO DK FI IS")
	quality      = set("hd fhd uhd sd 4k 8k hq lq hevc h265 h264 raw vip backup 50fps 60fps 1080p 720p tv")
	alsoNames    = set("jordan chad turkey guinea lebanon peru cuba panama mexico jersey america georgia")
	exceptions   = [][2]string{{"georgia", ""}, {"new mexico", "US"}, {"new jersey", "US"}, {"usa", "US"}, {"united states of america", "US"}, {"england", "GB"}, {"scotland", "GB"}, {"wales", "GB"}, {"great britain", "GB"},
		{"deutschland", "DE"}, {"españa", "ES"}, {"espana", "ES"}, {"italia", "IT"}, {"brasil", "BR"}, {"méxico", "MX"}, {"turkey", "TR"}, {"türkiye", "TR"}, {"holland", "NL"}, {"nederland", "NL"}, {"polska", "PL"}, {"suisse", "CH"}, {"schweiz", "CH"},
		{"österreich", "AT"}, {"belgique", "BE"}, {"sverige", "SE"}, {"norge", "NO"}, {"danmark", "DK"}, {"suomi", "FI"}}
	languages = [][2]string{{"arabic", "AR"}, {"arab", "AR"}, {"arabe", "AR"}, {"turkish", "TR"}, {"german", "DE"}, {"italian", "IT"}, {"portuguese", "PT"}, {"polish", "PL"}, {"greek", "GR"}, {"russian", "RU"}, {"dutch", "NL"}, {"romanian", "RO"}, {"albanian", "AL"},
		{"bulgarian", "BG"}, {"hungarian", "HU"}, {"ukrainian", "UA"}, {"persian", "IR"}, {"farsi", "IR"}, {"afghan", "AF"}, {"kurdish", "IQ"}, {"urdu", "PK"}, {"pakistani", "PK"}, {"indian", "IN"}, {"hindi", "IN"}, {"punjabi", "IN"}, {"tamil", "IN"}, {"telugu", "IN"}, {"malayalam", "IN"},
		{"bangla", "BD"}, {"bengali", "BD"}, {"filipino", "PH"}, {"pinoy", "PH"}, {"vietnamese", "VN"}, {"chinese", "CN"}, {"korean", "KR"}, {"japanese", "JP"}, {"israeli", "IL"}, {"hebrew", "IL"}, {"somali", "SO"}, {"british", "GB"},
		{"ex-yu", "RS"}, {"exyu", "RS"}, {"ex yu", "RS"}, {"balkan", "RS"}, {"nordic", "SE"}, {"scandinavia", "SE"}, {"scandinavian", "SE"}}
)

const (
	firmMarks = "|:]┃│║"
	notAMark  = "&'’.,+!?"
	sides     = "|[](){}:┃│║▎•✦★-"
)

func pairs(s string) map[string]string {
	m := map[string]string{}
	w := strings.Fields(s)
	for i := 0; i < len(w); i += 2 {
		m[w[i]] = w[i+1]
	}
	return m
}

func init() {
	taken := map[string]bool{}
	for _, e := range exceptions {
		taken[e[0]] = true
		countryNames = append(countryNames, country{e[1], e[0]})
	}
	for _, c := range strings.Split(strings.TrimSpace(countryData), "|") {
		countries = append(countries, country{c[:2], c[2:]})
		codes[c[:2]] = true
		if n := strings.ToLower(c[2:]); !taken[n] {
			countryNames = append(countryNames, country{c[:2], n})
		}
	}
	sort.SliceStable(countryNames, func(i, j int) bool { return len([]rune(countryNames[i].Name)) > len([]rune(countryNames[j].Name)) })
}

func toCountry(s string) string {
	u := strings.ToUpper(strings.TrimSpace(s))
	if len(u) < 2 || len(u) > 3 || notCountries[u] {
		return ""
	}
	if a := aliases[u]; a != "" {
		return a
	}
	if codes[u] {
		return u
	}
	return ""
}

// wanted turns the chosen countries into the codes channels carry. AR nearly always means Arabic.
func wanted(chosen []string) map[string]bool {
	m := map[string]bool{}
	for _, c := range chosen {
		m[c] = true
		if arab[c] {
			m["AR"] = true
		}
		if balkan[c] {
			m["RS"] = true
		}
		if nordic[c] {
			m["SE"] = true
		}
	}
	return m
}

// detect returns the country a channel is marked for, or "" when nothing says so clearly.
func detect(name, group, id, attr string) string {
	marked, _ := marker(name)
	if marked != "" && usStates[marked] && (byID(id) == "US" || group != "" && ofGroup(group) == "US") {
		return "US"
	}
	if marked != "" {
		return marked
	}
	for _, c := range strings.FieldsFunc(attr, func(r rune) bool { return r == ';' || r == ',' || r == ' ' }) {
		if c = toCountry(c); c != "" {
			return c
		}
	}
	if c := byID(id); c != "" {
		return c
	}
	if c := elsewhere(name); c != "" {
		if usStates[c] && ofGroup(group) == "US" {
			return "US"
		}
		return c
	}
	return ofGroup(group)
}

var groupCache = map[string]string{}

func ofGroup(group string) string {
	if group == "" {
		return ""
	}
	if c, ok := groupCache[group]; ok {
		return c
	}
	c := fromGroup(group)
	groupCache[group] = c
	return c
}

func fromGroup(group string) string {
	if c, _ := marker(group); c != "" {
		return c
	}
	// A group called just "FR" or "UK HD".
	only := []string{}
	for _, w := range strings.Fields(group) {
		if !quality[strings.ToLower(w)] {
			only = append(only, w)
		}
	}
	if len(only) == 1 && strings.Trim(only[0], "ABCDEFGHIJKLMNOPQRSTUVWXYZ") == "" {
		if c := toCountry(only[0]); c != "" {
			return c
		}
	}
	lower := strings.ToLower(group)
	for _, n := range countryNames {
		if hasWord(lower, n.Name) {
			if n.Code != "" {
				return n.Code
			}
			break
		}
	}
	if c := elsewhere(group); c != "" {
		return c
	}
	for _, l := range languages {
		if hasWord(lower, l[0]) {
			return l[1]
		}
	}
	return ""
}

func hasWord(text, word string) bool {
	for from := 0; ; {
		at := strings.Index(text[from:], word)
		if at < 0 {
			return false
		}
		at += from
		before := []rune(text[:at])
		after := []rune(text[at+len(word):])
		if (len(before) == 0 || !unicode.IsLetter(before[len(before)-1])) && (len(after) == 0 || !unicode.IsLetter(after[0])) {
			return true
		}
		from = at + 1
	}
}

func byID(id string) string {
	if i := strings.IndexByte(id, '@'); i >= 0 {
		id = id[:i]
	}
	i := strings.LastIndexByte(id, '.')
	if i < 0 || len(id)-i != 3 || domains[strings.ToUpper(id[i+1:])] {
		return ""
	}
	return toCountry(id[i+1:])
}

func in(r rune, s string) bool { return strings.ContainsRune(s, r) }
func word(r rune) bool         { return unicode.IsLetter(r) || unicode.IsDigit(r) }

// marker reads a country at the start of a name and says where the rest of the name begins.
func marker(s string) (string, int) {
	r := []rune(s)
	for i := 0; i+1 < len(r); i++ {
		if a, b := r[i]-0x1F1E6, r[i+1]-0x1F1E6; a >= 0 && a < 26 && b >= 0 && b < 26 {
			end := 0
			if i == 0 {
				end = 2
			}
			return toCountry(string([]rune{'A' + a, 'A' + b})), end
		}
	}
	start := 0
	for start < len(r) && !unicode.IsLetter(r[start]) {
		if unicode.IsDigit(r[start]) {
			return "", 0
		}
		start++
	}
	end := start
	for end < len(r) && unicode.IsLetter(r[end]) {
		end++
	}
	decorated := start > 0 && r[start-1] != ' ' || start > 1
	n := end - start
	if n > 3 {
		if decorated {
			return exact(s), 0
		}
		return "", 0
	}
	if n < 2 {
		return "", 0
	}
	w := string(r[start:end])
	upper := strings.ToUpper(w) == w
	next := end
	for next < len(r) && r[next] == ' ' {
		next++
	}
	if next >= len(r) {
		if decorated && upper {
			return toCountry(w), 0
		}
		return "", 0
	}
	m := r[next]
	isMark := !word(m) && !in(m, notAMark)
	rest := next
	switch {
	case isMark && in(m, firmMarks):
	case isMark && (m != '-' || next > end || next+1 < len(r) && r[next+1] == ' '):
		if !upper {
			return "", 0
		}
	case upper && plain[w] && !(unicode.IsDigit(m) && w == "CH") && !(w == "DE" && spanish(string(r[next:]))):
	default:
		return "", 0
	}
	for rest < len(r) && !word(r[rest]) {
		rest++
	}
	return toCountry(w), rest
}

func spanish(s string) bool {
	s = strings.ToLower(s)
	return strings.HasPrefix(s, "pel") || strings.HasPrefix(s, "la ") || strings.HasPrefix(s, "todo")
}

func exact(s string) string {
	s = strings.ToLower(strings.TrimFunc(s, func(r rune) bool { return !unicode.IsLetter(r) }))
	for _, n := range countryNames {
		if n.Name == s {
			return n.Code
		}
	}
	return ""
}

// elsewhere reads a country in the middle or at the end, more strictly, because words there are more often part of the name.
func elsewhere(s string) string {
	r := []rune(s)
	var before rune
	last, alone := "", false
	for start := 0; start < len(r); {
		if !word(r[start]) {
			if r[start] != ' ' {
				before = r[start]
			}
			start++
			continue
		}
		end := start
		for end < len(r) && word(r[end]) {
			end++
		}
		w := string(r[start:end])
		next := end
		for next < len(r) && r[next] == ' ' {
			next++
		}
		if (len(w) == 2 || len(w) == 3) && strings.Trim(w, "ABCDEFGHIJKLMNOPQRSTUVWXYZ") == "" && before != 0 && in(before, sides) && (next >= len(r) || in(r[next], sides)) && (before != '-' || start > 1 && r[start-1] == ' ') {
			if c := toCountry(w); c != "" {
				return c
			}
		}
		if !quality[strings.ToLower(w)] {
			last, alone = w, start > 0 && r[start-1] == ' '
		}
		before, start = 0, end
	}
	if alone && plain[last] && !notAtEnd[last] {
		return toCountry(last)
	}
	// "TF1 (fr)" and "TF1.fr"
	if t := strings.TrimRight(s, " "); strings.HasSuffix(t, ")") || strings.HasSuffix(t, "]") {
		if i := strings.LastIndexAny(t, "(["); i >= 0 {
			if c := toCountry(t[i+1 : len(t)-1]); c != "" {
				return c
			}
		}
	} else if c := byID(s); c != "" && s[len(s)-2:] == strings.ToLower(s[len(s)-2:]) {
		return c
	}
	lower := strings.ToLower(strings.TrimRight(s, " "))
	if i := strings.IndexAny(lower, "|:┃│║"); i > 3 {
		if c := exact(lower[:i]); c != "" {
			return c
		}
	}
	return trailingName(lower)
}

func trailingName(s string) string {
	t := strings.TrimRightFunc(s, func(r rune) bool { return !unicode.IsLetter(r) })
	for {
		i := strings.LastIndexFunc(t, func(r rune) bool { return !word(r) })
		if i < 0 || !quality[strings.TrimFunc(t[i:], func(r rune) bool { return !word(r) })] {
			break
		}
		t = strings.TrimRightFunc(t[:i], func(r rune) bool { return !word(r) })
	}
	for _, n := range countryNames {
		if len(t) > len(n.Name) && strings.HasSuffix(t, n.Name) {
			b := []rune(t[:len(t)-len(n.Name)])
			if unicode.IsLetter(b[len(b)-1]) {
				continue
			}
			if alsoNames[n.Name] {
				return ""
			}
			return n.Code
		}
	}
	return ""
}
