"""Rebuilds registry/epg-sources.json from live sources, dropping any that do not answer.

Run: python3 -I tools/build_registry.py <revision>
"""
import concurrent.futures as cf, datetime, email.utils, json, re, sys, urllib.request

UA = {"User-Agent": "KLIQTV-registry"}
SHARE = "https://epgshare01.online/epgshare01/"
# Files on EPGSHARE01 use ISO codes except the United Kingdom.
FIX = {"UK": "GB"}
FAST = {  # i.mjh.nz free-streaming guides, by country
    "PlutoTV": ["us", "gb", "ca", "de", "fr", "es", "it", "mx", "br", "dk", "no", "se", "ar", "cl"],
    "SamsungTVPlus": ["us", "gb", "ca", "au", "nz", "de", "fr", "es", "it", "in", "ch", "at", "kr"],
    "Plex": ["us", "gb", "ca", "au", "nz", "mx", "es", "fr"],
}
FAST_NAMES = {"PlutoTV": "Pluto TV", "SamsungTVPlus": "Samsung TV Plus", "Plex": "Plex"}

def head(url):
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=UA, method="HEAD"), timeout=25) as r:
            modified = r.headers.get("Last-Modified")
            age = None
            if modified:
                age = (datetime.datetime.now(datetime.timezone.utc) - email.utils.parsedate_to_datetime(modified)).days
            return int(r.headers.get("Content-Length") or 0), age
    except Exception as e:
        return None, str(e)

def main():
    names = {r.split(",")[1]: r.split(",")[0].strip('"') for r in urllib.request.urlopen("https://raw.githubusercontent.com/iptv-org/database/master/data/countries.csv").read().decode().splitlines()[1:]}
    listing = urllib.request.urlopen(urllib.request.Request(SHARE, headers=UA)).read().decode()
    sources = []
    for f, code, n in sorted(set(re.findall(r'(epg_ripper_([A-Z]{2})(\d)\.xml\.gz)"', listing))):
        iso = FIX.get(code, code)
        name = names.get(code) or names.get(iso) or iso
        sources.append(dict(id=f"epgshare-{code.lower()}{n}", name=f"{name} listings" + (f" {n}" if len(set(re.findall(rf"epg_ripper_{code}\d", listing))) > 1 else ""), countries=[iso], url=SHARE + f, homepage="https://epgshare01.online/", priority=50 + int(n)))
    for f, name, prio, note in [("US_LOCALS1", "US local stations", 60, "Large download. Best for wired or fast connections."), ("US_SPORTS1", "US sports channels", 65, None)]:
        sources.append(dict(id="epgshare-" + f.lower().replace("_", "-"), name=name, countries=["US"], url=f"{SHARE}epg_ripper_{f}.xml.gz", homepage="https://epgshare01.online/", priority=prio, note=note))
    for service, codes in FAST.items():
        for c in codes:
            sources.append(dict(id=f"mjh-{service.lower()}-{c}", name=f"{FAST_NAMES[service]} ({names.get('UK' if c == 'gb' else c.upper(), c.upper())})", countries=[c.upper()], url=f"https://i.mjh.nz/{service}/{c}.xml.gz", homepage="https://i.mjh.nz/", priority=80))
    with cf.ThreadPoolExecutor(6) as pool:
        results = list(pool.map(lambda s: head(s["url"]), sources))
    kept = []
    for s, (size, age) in zip(sources, results):
        if size is None or size < 2000 or (isinstance(age, int) and age > 7):
            print("dropped", s["id"], size, age, file=sys.stderr); continue
        s.update(rights="UNSTATED", updateHours=24, sizeMb=max(1, round(size / 1e6)))
        kept.append({k: v for k, v in s.items() if v is not None})
    doc = dict(schema=1, revision=int(sys.argv[1]), updated=datetime.date.today().isoformat(), sources=kept)
    text = json.dumps(doc, indent=1, ensure_ascii=False) + "\n"
    for path in ("registry/epg-sources.json", "app/src/main/assets/epg-sources.json"):
        open(path, "w").write(text)
    print(len(kept), "sources,", len({c for s in kept for c in s["countries"]}), "countries")
main()
