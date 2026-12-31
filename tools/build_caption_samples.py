"""Makes the small captioned streams that CaptionsTest plays. Needs ffmpeg.

    python3 -I tools/build_caption_samples.py app/src/test/resources/captions

cc.ts carries CEA-608 closed captions inside the H.264 picture data, the way US and Canadian channels
do, and nothing in the stream declares them. The other files carry ordinary subtitle tracks.
"""
import os, subprocess, sys

out = sys.argv[1]; size = sys.argv[2] if len(sys.argv) > 2 else "320x180"; os.makedirs(out, exist_ok=True)
RATE = int(sys.argv[3]) if len(sys.argv) > 3 else 30; SECONDS = 12
LINES = ["HELLO FROM CAPTIONS", "SECOND CAPTION HERE", "THIRD CAPTION HERE", "LAST CAPTION HERE"]
def ff(*a, **k): return subprocess.run(["ffmpeg", "-v", "error", "-y", *a], check=True, **k)

def odd(b): return b | (0x80 if bin(b).count("1") % 2 == 0 else 0)
def pairs():
    """One byte pair a frame: each caption is loaded out of sight and shown on the whole and half second."""
    frames = [(0, 0)] * (RATE * SECONDS); each = RATE * SECONDS // len(LINES)
    for n, text in enumerate(LINES):
        text += " " * (len(text) % 2); at = n * each
        codes = [(0x14, 0x20)] * 2 + [(0x14, 0x2E)] * 2 + [(0x14, 0x70)] * 2 + [(ord(a), ord(b)) for a, b in zip(text[::2], text[1::2])] + [(0x14, 0x2F)] * 2
        frames[at:at + len(codes)] = codes
    return frames

def sei(pair):
    cc = bytes([0xFC, odd(pair[0]), odd(pair[1])])
    body = b"\xB5\x00\x31GA94\x03" + bytes([0x40 | 1, 0xFF]) + cc + b"\xFF"
    raw = bytes([4, len(body)]) + body + b"\x80"; safe = bytearray(); zeros = 0
    for b in raw:
        if zeros >= 2 and b <= 3: safe.append(3); zeros = 0
        safe.append(b); zeros = zeros + 1 if b == 0 else 0
    return b"\x00\x00\x00\x01\x06" + bytes(safe)

def captioned(h264):
    """Puts each frame's captions right before its first slice."""
    units = [u for u in h264.replace(b"\x00\x00\x00\x01", b"\x00\x00\x01").split(b"\x00\x00\x01") if u]; todo = iter(pairs()); done = bytearray(); fresh = True
    for u in units:
        kind = u[0] & 31
        if kind == 9: fresh = True
        if kind in (1, 5) and fresh: done += sei(next(todo, (0, 0))); fresh = False
        done += b"\x00\x00\x00\x01" + u
    return bytes(done)

p = lambda name: os.path.join(out, name)
video = subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"testsrc=s={size}:r={RATE}:d={SECONDS}", "-c:v", "libx264", "-preset", "veryfast", "-crf", "34", "-pix_fmt", "yuv420p", "-bf", "0", "-g", str(RATE), "-x264-params", "aud=1:slices=1", "-f", "h264", "-"], check=True, stdout=subprocess.PIPE).stdout
sound = ["-f", "lavfi", "-t", str(SECONDS), "-i", "sine=440:r=48000"]; encode = ["-c:v", "copy", "-c:a", "aac", "-b:a", "24k", "-ac", "1"]
ff("-r", str(RATE), "-f", "h264", "-i", "-", *sound, "-map", "0", "-map", "1", *encode, p("cc.ts"), input=captioned(video))
clock = lambda s, dot: f"00:00:{s:02d}{dot}000"
for code, word in (("en", "ENGLISH LINE"), ("es", "LINEA ESPANOLA")):
    with open(p(f"{code}.srt"), "w") as f: f.write("".join(f"{n + 1}\n{clock(n * 3, ',')} --> {clock(n * 3 + 3, ',')}\n{word} {n + 1}\n\n" for n in range(SECONDS // 3)))
common = ["-r", str(RATE), "-f", "h264", "-i", "-", *sound, "-i", p("en.srt"), "-i", p("es.srt"), "-map", "0", "-map", "1", "-map", "2", "-map", "3", *encode, "-metadata:s:s:0", "language=eng", "-metadata:s:s:1", "language=spa", "-disposition:s", "0"]
ff(*common, "-c:s", "srt", p("movie.mkv"), input=video)
ff(*common, "-c:s", "mov_text", "-movflags", "+faststart", p("movie.mp4"), input=video)
# HLS with its subtitles in separate WebVTT files, and the closed captions of cc.ts undeclared.
ff("-i", p("cc.ts"), "-c", "copy", "-f", "hls", "-hls_time", "4", "-hls_list_size", "0", "-hls_segment_filename", p("cc%d.ts"), p("cc.m3u8"))
for code in ("en", "es"):
    ff("-i", p(f"{code}.srt"), p(f"{code}.vtt")); os.remove(p(f"{code}.srt"))
    text = open(p(f"{code}.vtt")).read().replace("WEBVTT\n", "WEBVTT\nX-TIMESTAMP-MAP=LOCAL:00:00:00.000,MPEGTS:126000\n", 1); open(p(f"{code}.vtt"), "w").write(text)
    open(p(f"{code}.m3u8"), "w").write(f"#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:{SECONDS}\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:{SECONDS}.0,\n{code}.vtt\n#EXT-X-ENDLIST\n")
open(p("subs.m3u8"), "w").write("#EXTM3U\n" + "".join(f'#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",NAME="{n}",LANGUAGE="{c}",AUTOSELECT=YES,DEFAULT=NO,URI="{c}.m3u8"\n' for c, n in (("en", "English"), ("es", "Español"))) + f'#EXT-X-STREAM-INF:BANDWIDTH=300000,RESOLUTION={size},CODECS="avc1.42c00d,mp4a.40.2",SUBTITLES="s"\ncc.m3u8\n')
