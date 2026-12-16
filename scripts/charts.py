#!/usr/bin/env python3
"""Builds the Explore tab's lists of well-known shows from open data.

Podcast Index's weekly database says which shows exist, what they're about and whether they're
still going. Its popularity score can't rank them: tens of thousands share the top value. So the
order comes from how often people read each podcast's English Wikipedia article. Wikidata connects
the two. None of this needs a key, and all of it may be reused: the database's terms allow
redistribution, and Wikidata and the page views are in the public domain (CC0).

It stops without writing anything when the result looks wrong, so a bad week can't replace a good
list. charts.yml runs it and publishes the result on the "charts" branch, where the app reads it.

Usage: charts.py DATABASE OUTPUT.json
"""
import collections
import datetime
import json
import re
import sqlite3
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

DATABASE, OUTPUT = sys.argv[1], sys.argv[2]
AGENT = "ListenPodcastCharts/1.0 (https://github.com/jawsh207/Podcast)"
ACTIVE_DAYS = 45
WELL_KNOWN = 50
PER_TOPIC = 30
# Fewer shows than this means a source has changed or failed. A normal week has almost 400.
FEWEST_SHOWS = 250

# Same names and categories as Topics.kt.
TOPICS = {
    "News": ["news"], "Comedy": ["comedy"], "True Crime": ["true crime"], "Technology": ["technology"],
    "Business": ["business"], "Science": ["science"], "History": ["history"],
    "Health & Fitness": ["health", "fitness"], "Society & Culture": ["society", "culture"],
    "Sports": ["sports"], "Arts": ["arts"], "Kids & Family": ["kids", "family"], "Education": ["education"],
    "TV & Film": ["tv", "film"], "Music": ["music"], "Leisure": ["leisure"],
}

# Everything with an Apple Podcasts id (P5842) and an English Wikipedia article, with its types.
QUERY = """
SELECT ?apple ?article (GROUP_CONCAT(DISTINCT ?type; separator="|") AS ?types) WHERE {
  ?item wdt:P5842 ?apple .
  ?article schema:about ?item ; schema:isPartOf <https://en.wikipedia.org/> .
  OPTIONAL { ?item wdt:P31/rdfs:label ?type . FILTER(LANG(?type) = "en") }
} GROUP BY ?apple ?article
"""


def report(title, lines):
    """Shows a section in the log and as a note on the run."""
    text = "\n".join(lines)
    print("## %s\n%s\n" % (title, text), flush=True)
    safe = text.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print("::notice title=%s::%s" % (title, safe[:30_000]))


def fetch(url, **headers):
    """Reads JSON, waiting as long as the server asks when it's busy. None when there's nothing there."""
    for attempt in range(6):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": AGENT, **headers})
            with urllib.request.urlopen(request, timeout=90) as answer:
                return json.load(answer)
        except urllib.error.HTTPError as error:
            if error.code == 404:
                return None
            if error.code not in (429, 500, 502, 503, 504):
                raise
            wait = error.headers.get("Retry-After") or ""
            time.sleep(int(wait) if wait.isdigit() else 5 * (attempt + 1))
        except (urllib.error.URLError, TimeoutError):
            time.sleep(5 * (attempt + 1))
    raise SystemExit("Gave up on " + url)


def active_shows(wanted):
    """The wanted Apple ids' shows that are still going, by id."""
    db = sqlite3.connect("file:%s?mode=ro" % DATABASE, uri=True)
    db.row_factory = sqlite3.Row
    db.text_factory = lambda raw: raw.decode("utf-8", "replace")
    newest = db.execute("SELECT max(newestItemPubdate) FROM podcasts WHERE newestItemPubdate < ?",
                        (int(time.time()),)).fetchone()[0]
    found, listed = {}, 0
    for row in db.execute("SELECT * FROM podcasts WHERE itunesId > 0"):
        if row["itunesId"] not in wanted:
            continue
        listed += 1
        if row["dead"] or row["duplicateOf"] or not newest - ACTIVE_DAYS * 86_400 <= (row["newestItemPubdate"] or 0) <= newest:
            continue
        old = found.get(row["itunesId"])
        if old is None or (row["episodeCount"] or 0) > old["episodes"]:
            found[row["itunesId"]] = {
                "title": (row["title"] or "").strip(), "author": (row["itunesAuthor"] or "").strip(),
                "feed": row["url"], "image": row["imageUrl"] or "", "itunesId": row["itunesId"],
                "categories": [row["category%d" % n] for n in range(1, 11) if row["category%d" % n]],
                "episodes": row["episodeCount"] or 0,
            }
    return found, listed


known = fetch("https://query.wikidata.org/sparql?format=json&query=" + urllib.parse.quote(QUERY))["results"]["bindings"]
candidates, kinds = collections.defaultdict(set), collections.Counter()
for entry in known:
    apple = entry["apple"]["value"]
    types = entry.get("types", {}).get("value", "")
    kinds["podcast" if "podcast" in types.lower() else "other"] += 1
    # Leave out TV channels, magazines and so on, whose articles are read for other reasons.
    if apple.isdigit() and "podcast" in types.lower():
        candidates[int(apple)].add(entry["article"]["value"].rsplit("/wiki/", 1)[1])

shows, listed = active_shows(candidates)


def plain(text):
    """A title reduced to its letters and digits, without a closing "(podcast)"."""
    return re.sub(r"\W+|_", "", re.sub(r"[ _]\([^)]*\)$", "", text).lower())


def own_article(show, names):
    """The article that is about this show. Wikidata sometimes links a show to a predecessor's too,
    so the closest title wins, and the choice is the same every week."""
    title = plain(show["title"])

    def distance(name):
        article = plain(urllib.parse.unquote(name))
        return 0 if article == title else 1 if article in title or title in article else 2

    return min(names, key=lambda name: (distance(name), name))


articles = {apple: own_article(show, candidates[apple]) for apple, show in shows.items()}

# The last three whole months of page views by people, not bots.
this_month = datetime.date.today().replace(day=1)
last = this_month - datetime.timedelta(days=1)
first = last
for _ in range(2):
    first = first.replace(day=1) - datetime.timedelta(days=1)
span = "%s00/%s00" % (first.replace(day=1).strftime("%Y%m%d"), last.strftime("%Y%m%d"))
for apple, show in shows.items():
    name = urllib.parse.quote(urllib.parse.unquote(articles[apple]), safe="")
    views = fetch("https://wikimedia.org/api/rest_v1/metrics/pageviews/per-article/en.wikipedia/all-access/user/%s/monthly/%s"
                  % (name, span))
    show["views"] = sum(item["views"] for item in views["items"]) if views else 0
    time.sleep(0.1)



def is_video(show):
    return "video" in show["title"].lower()


# Some shows have an audio and a video feed with the same article. Keep the audio one, or failing
# that the one with the most episodes.
by_article = {}
for apple, show in shows.items():
    if not show["views"] or not show["title"]:
        continue
    old = by_article.get(articles[apple])
    if old is None or (is_video(show), -show["episodes"]) < (is_video(old), -old["episodes"]):
        by_article[articles[apple]] = show
order = sorted(by_article.values(), key=lambda s: -s["views"])


def ranked(wanted=None):
    return [s for s in order if not wanted or any(c.lower() in wanted for c in s["categories"])]


charts = {"Well known": ranked(), **{name: ranked(set(words)) for name, words in TOPICS.items()}}
if len(order) < FEWEST_SHOWS:
    print("::error title=Charts::Only %d shows found, so nothing is published." % len(order))
    raise SystemExit(1)


def public(show):
    return {key: show[key] for key in ("title", "author", "feed", "image", "itunesId", "categories")}


with open(OUTPUT, "w") as out:
    json.dump({
        "made": int(time.time()),
        "wellKnown": [public(s) for s in order[:WELL_KNOWN]],
        "topics": {name: [public(s) for s in charts[name][:PER_TOPIC]] for name in TOPICS},
    }, out, ensure_ascii=False, separators=(",", ":"))


def line(number, show):
    return "%d. %s — %s [%d views, %s]" % (number, show["title"][:60], show["author"][:30], show["views"],
                                          "/".join(show["categories"][:3]))


report("Coverage", [
    "Wikidata entries: %s" % dict(kinds), "podcasts with an article: %d" % len(candidates),
    "with more than one: " + "; ".join("%s -> %s" % (sorted(candidates[a]), articles[a]) for a in shows if len(candidates[a]) > 1),
    "rows in the database for them: %d; still going: %d; with views: %d" % (listed, len(shows), len(order)),
    "views counted: " + span,
    "shows per list: " + ", ".join("%s %d" % (k, len(v)) for k, v in charts.items()),
])
report("Well known", [line(n, s) for n, s in enumerate(order[:WELL_KNOWN], 1)])
