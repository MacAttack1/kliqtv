"""Test provider for development: an M3U playlist, an Xtream login, an XMLTV guide and real live streams.

    python3 -I tools/devserver/server.py --channels 1000

From the Android emulator the address is http://10.0.2.2:8899/playlist.m3u, or an Xtream login with
server http://10.0.2.2:8899, user "demo" and password "demo". Every name, listing and picture is
made up. Needs ffmpeg. Channel numbers ending in 9 are broken on purpose, to test error messages.
"""
import argparse, gzip, json, os, subprocess, tempfile, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse
from xml.sax.saxutils import escape

p = argparse.ArgumentParser(); p.add_argument("--channels", type=int, default=200); p.add_argument("--movies", type=int, default=400, help="how many movies the login offers, with a tenth as many series"); p.add_argument("--foreign", type=int, default=0, help="this many channels at the end are French or Arabic and say so in their name"); p.add_argument("--port", type=int, default=8899); p.add_argument("--media", default=os.path.join(tempfile.gettempdir(), "kliq-media")); p.add_argument("--size", default="640x360"); p.add_argument("--rate", type=int, default=25); p.add_argument("--kbps", type=int, default=0, help="limit playlist and guide downloads to this speed")
p.add_argument("--captions", help="a folder from build_caption_samples.py: every channel then has closed captions and every film subtitles")
A = p.parse_args(); os.makedirs(A.media, exist_ok=True)

GROUPS = ["Entertainment", "News", "Sports", "Movies", "Kids", "Documentary", "Music", "Regional"]
FIRST = ["North", "Harbour", "Copper", "Meridian", "Lantern", "Summit", "Orchard", "Beacon", "Cedar", "Atlas", "Willow", "Falcon", "Juniper", "Granite", "Coral", "Prairie"]
KIND = {"Entertainment": "One", "News": "News", "Sports": "Sport", "Movies": "Cinema", "Kids": "Kids", "Documentary": "Explorer", "Music": "Hits", "Regional": "Local"}
SHOWS = {
    "Entertainment": ["The Long Weekend", "Kitchen Table", "Second Floor", "Quiz Night", "The Understudy", "House on Mill Lane"], "News": ["Morning Report", "World Today", "The Briefing", "Business Hour", "Evening News", "Weather Desk"],
    "Sports": ["Live Football: City v Rovers", "Cycling: Mountain Stage", "Match Review", "Tennis: Semi-final", "The Dugout", "Rowing Finals"], "Movies": ["The Glass Harbour", "Night Train North", "Paper Moons", "The Cartographer", "Salt Road"],
    "Kids": ["Pip and the Otter", "Robot School", "Tiny Explorers", "The Cloud Factory"], "Documentary": ["Deep Water", "Cities at Night", "The Bridge Builders", "Wild Uplands"], "Music": ["Top Forty", "Unplugged Sessions", "Late Jazz", "Festival Rewind"], "Regional": ["Local Matters", "Coast and Country", "Market Day"],
}

ABOUT = {
    "Entertainment": "Old friends meet again, and one of them has been keeping a secret about the house.", "News": "The day's main stories, with reports from around the region and the weather.", "Sports": "Full coverage with pictures from every angle and analysis afterwards.",
    "Movies": "A mapmaker follows an unfinished chart across the mountains and finds who left it behind.", "Kids": "Pip and friends build something new, and it does not go quite to plan.", "Documentary": "A year with the people and animals who live beside a high mountain lake.",
    "Music": "Live sets, new releases and requests all evening.", "Regional": "Stories from towns and villages near you.",
}

def channel(i):
    g = GROUPS[i % len(GROUPS)]; n = f"{FIRST[(i // len(GROUPS)) % len(FIRST)]} {KIND[g]}"; series = i // (len(GROUPS) * len(FIRST))
    return dict(id=i + 1, group=g, name=n + (f" {series + 1}" if series else ""), epg=f"ch{i + 1}.demo")

CH = [channel(i) for i in range(A.channels)]
for c in CH[len(CH) - A.foreign:] if A.foreign else []: mark = ["FR: ", "FR| ", "AR - "][c["id"] % 3]; c["name"] = mark + c["name"]
FILMS = ["The Glass Harbour", "Night Train North", "Paper Moons", "The Cartographer", "Salt Road", "A Quiet Orbit", "The Last Lamplighter", "Copper Sky", "Winter Garden", "The Long Weekend", "Tidewater", "Seven Bridges", "The Understudy", "Falcon Ridge", "Letters to Nobody", "Small Hours"]
SERIES = ["House on Mill Lane", "Second Floor", "Wild Uplands", "The Bridge Builders", "Harbour Watch", "Cities at Night", "Kitchen Table", "Deep Water"]
SHELVES = ["Drama", "Adventure", "Family", "Comedy", "Documentary", "FR | Cinema", "XXX Adults"]
PLOT = "A mapmaker follows an unfinished chart across the mountains and finds who left it behind. The road is longer than anyone told her, and winter is early."
def nth(names, i): return names[i % len(names)] + (f" {i // len(names) + 1}" if i >= len(names) else "")
clip = os.path.join(A.media, f"clip-{A.size}-{A.rate}.ts"); hls = os.path.join(A.media, "hls"); os.makedirs(hls, exist_ok=True)
if A.captions: clip = os.path.join(A.captions, "cc.ts")
if not os.path.exists(clip):
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"testsrc2=s={A.size}:r={A.rate}", "-f", "lavfi", "-i", "sine=440:r=48000", "-f", "lavfi", "-i", "sine=660:r=48000", "-map", "0", "-map", "1", "-map", "2", "-t", "60", "-c:v", "libx264", "-profile:v", "baseline", "-preset", "veryfast", "-g", str(A.rate), "-b:v", "600k", "-c:a", "aac", "-b:a", "64k", "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=spa", clip], check=True)
subprocess.Popen(["ffmpeg", "-v", "error", "-y", "-re", "-stream_loop", "-1", "-i", clip, "-map", "0:v", "-map", "0:a:0", "-c", "copy", "-f", "hls", "-hls_time", "2", "-hls_list_size", "6", "-hls_flags", "delete_segments", os.path.join(hls, "live.m3u8")])

# A film with its index at the front, so a player can jump about in it.
film = os.path.join(A.media, f"film-{A.size}-{A.rate}.mp4")
if not os.path.exists(film): subprocess.run(["ffmpeg", "-v", "error", "-y", "-stream_loop", "9", "-i", clip, "-map", "0", "-c", "copy", "-bsf:a", "aac_adtstoasc", "-movflags", "+faststart", film], check=True)

if A.captions: film = os.path.join(A.captions, "movie.mkv")

def guide():
    t = lambda s: time.strftime("%Y%m%d%H%M%S +0000", time.gmtime(s)); start = int(time.time()) // 3600 * 3600 - 6 * 3600
    yield '<?xml version="1.0" encoding="UTF-8"?>\n<tv generator-info-name="kliq devserver">\n'
    for c in CH: yield f'<channel id="{c["epg"]}"><display-name>{escape(c["name"])}</display-name></channel>\n'
    for c in CH:
        s = start; k = c["id"]; shows = SHOWS[c["group"]]
        while s < start + 60 * 3600:
            length = [1800, 3600, 5400, 1800, 2700][k % 5]; title = shows[k % len(shows)]
            yield f'<programme start="{t(s)}" stop="{t(s + length)}" channel="{c["epg"]}"><title>{escape(title)}</title><desc>{escape(ABOUT[c["group"]])}</desc><category>{c["group"]}</category><icon src="http://10.0.2.2:{A.port}/art.jpg"/><episode-num system="onscreen">S{k % 7 + 1} E{k % 12 + 1}</episode-num></programme>\n'
            s += length; k += 1
    yield "</tv>\n"

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): print(time.strftime("%H:%M:%S"), self.command, self.path.split("?")[0], flush=True)
    def send(self, body, kind="text/plain", code=200):
        body = body if isinstance(body, bytes) else body.encode(); self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body))); self.end_headers()
        if A.kbps and len(body) > 65536:
            step = A.kbps * 125 // 4
            for i in range(0, len(body), step): self.wfile.write(body[i:i + step]); time.sleep(0.25)
        else: self.wfile.write(body)
    def stream(self):
        self.send_response(200); self.send_header("Content-Type", "video/mp2t"); self.send_header("Connection", "close"); self.end_headers(); self.close_connection = True
        f = subprocess.Popen(["ffmpeg", "-v", "error", "-re", "-stream_loop", "-1", "-i", clip, "-map", "0", "-c", "copy", "-f", "mpegts", "-"], stdout=subprocess.PIPE)
        try:
            while b := f.stdout.read(16384): self.wfile.write(b)
        except OSError: pass
        finally: f.kill(); f.wait()
    def file(self, path, kind):
        """Sends a file, or the part of it that was asked for."""
        size = os.path.getsize(path); first, last = 0, size - 1; r = self.headers.get("Range", "")
        if r.startswith("bytes="): a, b = r[6:].split("-"); first = int(a); last = min(int(b), last) if b else last
        if first >= size: return self.send("", code=416)
        self.send_response(206 if r else 200); self.send_header("Content-Type", kind); self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Length", str(last - first + 1))
        if r: self.send_header("Content-Range", f"bytes {first}-{last}/{size}")
        self.end_headers()
        with open(path, "rb") as f:
            f.seek(first); left = last - first + 1
            try:
                while left > 0 and (b := f.read(min(65536, left))): self.wfile.write(b); left -= len(b)
            except OSError: self.close_connection = True
    def on_demand(self, act, q, base):
        cat = q.get("category_id"); pic = lambda i: f"{base}/poster/{i % 24}.jpg"
        if act == "get_vod_categories": return [{"category_id": str(i + 10), "category_name": n} for i, n in enumerate(SHELVES)]
        if act == "get_series_categories": return [{"category_id": "20", "category_name": "Drama series"}, {"category_id": "21", "category_name": "Documentaries"}]
        if act == "get_vod_streams": return [{"num": i, "name": f"{nth(FILMS, i)} ({2025 - i % 40})", "stream_id": i + 1, "stream_icon": pic(i), "rating": f"{5 + i % 5}.{i % 10}", "added": str(1760000000 - i * 5000), "category_id": str(i % len(SHELVES) + 10), "container_extension": "mp4"} for i in range(A.movies) if cat in (None, str(i % len(SHELVES) + 10))]
        if act == "get_series": return [{"num": i, "name": nth(SERIES, i), "series_id": i + 1, "cover": pic(i + 5), "rating": "8", "last_modified": str(1760000000 - i * 5000), "category_id": str(20 + i % 2)} for i in range(A.movies // 10) if cat in (None, str(20 + i % 2))]
        if act == "get_vod_info": return {"info": {"plot": PLOT, "cast": "Ada Moor, Tomas Lind, Ines Calder", "director": "R. Hale", "genre": "Drama, Adventure", "duration_secs": 600, "backdrop_path": [f"{base}/art.jpg"]}, "movie_data": {"stream_id": int(q.get("vod_id", 1))}}
        if act == "get_series_info": return {"info": {"plot": "Three families share one old house and one kitchen table.", "genre": "Drama", "cast": "Ada Moor, Tomas Lind", "rating": "8.1", "releaseDate": "2022-03-01", "backdrop_path": [f"{base}/art.jpg"]}, "episodes": {str(s): [{"id": str(s * 100 + e), "episode_num": e, "title": f"Part {e}", "container_extension": "mp4", "season": s, "info": {"duration_secs": 600, "plot": ABOUT["Entertainment"], "movie_image": f"{base}/art.jpg"}} for e in range(1, 7)] for s in (1, 2)}}
    def do_GET(self):
        u = urlparse(self.path); q = {k: v[0] for k, v in parse_qs(u.query).items()}; base = f"http://{self.headers.get('Host')}"; path = u.path
        if path == "/playlist.m3u":
            out = [f'#EXTM3U x-tvg-url="{base}/guide.xml.gz"']
            for c in CH: out += [f'#EXTINF:-1 tvg-id="{c["epg"]}" tvg-logo="{base}/logo/{c["id"]}.png" tvg-chno="{c["id"]}" group-title="{c["group"]}",{c["name"]}', f"{base}/live/demo/demo/{c['id']}.{'m3u8' if c['id'] % 2 else 'ts'}"]
            self.send("\n".join(out), "audio/x-mpegurl")
        elif path in ("/guide.xml.gz", "/xmltv.php"): self.send(gzip.compress("".join(guide()).encode(), 3), "application/gzip")
        elif path == "/player_api.php":
            ok = q.get("username") == "demo" and q.get("password") == "demo"; act = q.get("action")
            if not ok: r = {"user_info": {"auth": 0}}
            elif act == "get_live_categories": r = [{"category_id": str(i + 1), "category_name": g} for i, g in enumerate(GROUPS)]
            elif act == "get_live_streams": r = [{"num": c["id"], "name": c["name"], "stream_id": c["id"], "stream_icon": f"{base}/logo/{c['id']}.png", "epg_channel_id": c["epg"], "category_id": str(GROUPS.index(c["group"]) + 1)} for c in CH]
            elif act: r = self.on_demand(act, q, base) or []
            else: r = {"user_info": {"auth": 1, "status": "Active", "exp_date": str(int(time.time()) + 90 * 86400), "max_connections": "2"}, "server_info": {"url": "10.0.2.2"}}
            self.send(json.dumps(r), "application/json")
        elif path.startswith("/live/"):
            name = path.rsplit("/", 1)[1]; n = int(name.split(".")[0]) if name.split(".")[0].isdigit() else 0
            if n % 10 == 9: self.send("gone", code=404)
            elif name.endswith(".m3u8"): self.send(open(os.path.join(hls, "live.m3u8")).read().replace("live", f"{base}/hls/live"), "application/vnd.apple.mpegurl")
            else: self.stream()
        elif path.startswith(("/movie/", "/series/")): self.file(film, "video/mp4")
        elif path.startswith("/poster/"): self.poster(int(os.path.basename(path).split(".")[0]))
        elif path.startswith("/hls/"):
            f = os.path.join(hls, os.path.basename(path)); self.send(open(f, "rb").read(), "video/mp2t") if os.path.exists(f) else self.send("gone", code=404)
        elif path == "/art.jpg" and os.path.exists(os.path.join(A.media, "art.jpg")): self.send(open(os.path.join(A.media, "art.jpg"), "rb").read(), "image/jpeg")
        elif path.startswith("/logo/"): self.logo(int(os.path.basename(path).split(".")[0]))
        else: self.send("not found", code=404)
    def poster(self, n):
        f = os.path.join(A.media, f"poster-{n}.jpg")
        if not os.path.exists(f):
            a, b = [("0x1D3557", "0xE63946"), ("0x264653", "0xE9C46A"), ("0x3D2C5E", "0xF28482"), ("0x0B3D2E", "0xF6BD60"), ("0x5F0F40", "0xFB8B24"), ("0x14213D", "0x8ECAE6")][n % 6]
            x, y, w = 60 + n * 37 % 160, 120 + n * 53 % 160, 90 + n * 29 % 90
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"gradients=s=342x513:c0={a}:c1={b}:x0=0:y0=0:x1={60 + n * 40 % 280}:y1=513:nb_colors=2:d=1", "-vf", f"drawbox={x}:{y}:{w}:{w * 2}:{b}@0.55:t=fill,drawbox=0:{380 + n * 11 % 60}:342:140:{a}:t=fill", "-frames:v", "1", f + ".tmp.jpg"], check=True); os.replace(f + ".tmp.jpg", f)
        self.send(open(f, "rb").read(), "image/jpeg")
    def logo(self, n):
        f = os.path.join(A.media, f"logo-{n % 48}.png")
        if not os.path.exists(f):
            colors = ["#E2574C", "#3FA7D6", "#59CD90", "#FAC05E", "#B084CC", "#F79D84"]; c = colors[n % 6]; shape = ["drawbox=20:20:80:80", "drawbox=60:10:40:100", "drawbox=10:45:140:30"][n % 3]
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "color=black@0.0:s=160x120,format=rgba", "-vf", f"{shape}:{c}:t=fill:replace=1,drawbox=110:70:36:36:white:t=fill:replace=1", "-frames:v", "1", f + ".tmp.png"], check=True); os.replace(f + ".tmp.png", f)
        self.send(open(f, "rb").read(), "image/png")

print(f"{len(CH)} channels on port {A.port}", flush=True); ThreadingHTTPServer(("0.0.0.0", A.port), H).serve_forever()
