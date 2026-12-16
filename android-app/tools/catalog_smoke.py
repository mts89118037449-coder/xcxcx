"""Read-only catalog checks. No accounts or user data. Not a playback or regional test."""
import concurrent.futures
import json
import subprocess
import time
from urllib.parse import quote

# Each fixture checks for nonempty results, rather than a successful HTTP status.
cases = {
    "Zaycev": ("https://zaycev.net/api/external/pages/search/tracks?q=music&page=1&limit=10", "trackIds"),
    "Hitmotop": ("https://ru.hitmos.site/search?q=music", "html:data-musmeta="),
    "Muzofond": ("https://muzofond.fm/search/music", "html:data-duration="),
    "LightAudio": ("https://web.ligaudio.ru/mp3/music", 'html:itemprop="byArtist"'),
    "Bandcamp": ("https://bandcamp.com/search?item_type=t&q=piano", "html:searchresult"),
    "Audius": ("https://api.audius.co/v1/tracks/search?query=music&app_name=SoundAura", "data"),
    "Hearthis": ("https://api-v2.hearthis.at/search/?t=house&page=1&count=5", ""),
    "JioSaavn": ("https://saavn.sumit.co/api/search/songs?query=love&limit=5", "data.results"),
    "Yandex": ("https://api.music.yandex.net/search?type=track&page=0&text=music", "result.tracks.results"),
    "Rutube": ("https://rutube.ru/api/search/video/?query=music", "results"),
    "Dailymotion": ("https://api.dailymotion.com/videos?limit=8&fields=title,duration,url,owner.screenname,thumbnail_240_url&search=music","list"),
    "Mixcloud": ("https://api.mixcloud.com/search/?type=cloudcast&q=house","data"),
    "PROMODJ": ("https://promodj.com/search?mode=audio&results=1&searchfor=house","results"),
    "Openverse": ("https://api.openverse.org/v1/audio/?category=music&mature=false&page_size=10&q=piano","results"),
    "Scott Buckley": ("https://www.scottbuckley.com.au/library/wp-json/wp/v2/posts?search=signal",""),
    "ccMixter": ("https://ccmixter.org/api/query?f=json&limit=10&search=piano",""),
}
for station, ident in [("The Current",211872343),("KEXP",121393815),("KUTX",599651321),("KPSU",878736550)]:
    cases[station] = (f"https://itunes.apple.com/lookup?id={ident}&entity=podcastEpisode&limit=35","results")
for label, host in [("Wikimedia Commons","commons.wikimedia.org"),("Википедия RU","ru.wikipedia.org")]:
    cases[label] = (f"https://{host}/w/api.php?action=query&format=json&formatversion=2&generator=search&gsrnamespace=6&gsrlimit=12&prop=imageinfo&iiprop=url%7Cmime%7Cmetadata&gsrsearch=piano%20filetype%3Aaudio","query.pages")
for name, query in [
    ("Русский архив","mediatype:audio AND language:rus AND music"),
    ("Internet Archive","mediatype:audio AND piano"),
    ("Tunguska","mediatype:audio AND Tunguska"),
    ("Musopen","mediatype:audio AND collection:musopen AND piano"),
    ("Free Music Archive","mediatype:audio AND collection:freemusicarchive AND music"),
    ("Internet Archive Netlabels","mediatype:audio AND collection:netlabels AND music"),
    ("Live Music Archive",'(Holly Bowling Fast Enough For You) AND mediatype:etree AND collection:etree AND (format:"Flac" OR format:"VBR MP3") AND NOT access-restricted-item:true')]:
    cases[name] = ("https://archive.org/advancedsearch.php?rows=3&output=json&fl%5B%5D=identifier&q="+quote(query),"response.docs")


def check(name):
    url, path = cases[name]
    start = time.monotonic()
    proc = subprocess.run(["curl","-q","--proto","=https","-sL","--max-time","10","--max-filesize","4000000","-A","SoundAura catalog QA","-w","\n%{http_code}",url], capture_output=True)
    raw, _, status = proc.stdout.rpartition(b"\n")
    result = {"catalog":name, "ms":round((time.monotonic()-start)*1000), "http":status.decode(), "curl":proc.returncode}
    if proc.returncode or status != b"200":
        return result
    try:
        if path.startswith("html:"):
            if b"<title>Client Challenge</title>" in raw:
                result["error"] = "client-challenge"
                return result
            result["markers"] = raw.count(path[5:].encode())
            return result
        rows = json.loads(raw)
        if isinstance(rows, dict) and isinstance(rows.get("error"), dict):
            result["error"] = str(rows["error"].get("code", "api-error"))[:70]
            return result
        for field in path.split(".") if path else ():
            rows = rows[field]
        if not isinstance(rows,list):
            raise TypeError
        if "itunes.apple.com" in url:
            rows = [row for row in rows if row.get("episodeUrl")]
        result["rows"] = len(rows)
    except (KeyError, ValueError, TypeError):
        result["schema"] = "unexpected"
    return result


if __name__ == "__main__":
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        print(json.dumps(list(pool.map(check, cases)), ensure_ascii=False, indent=2))
