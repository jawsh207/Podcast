#!/usr/bin/env python3
"""Builds lists of popular shows from Podcast Index's public weekly database.

Writes one JSON file with an overall list and one for each Explore topic, and prints a report to
judge them by. Podcast Index's terms allow storing and redistributing this download; its API isn't
used here.

Usage: charts.py DATABASE OUTPUT.json
"""
import collections
import json
import re
import sqlite3
import sys
import time

DATABASE, OUTPUT = sys.argv[1], sys.argv[2]
LANGUAGE = "en"
ACTIVE_DAYS = 45
PER_LIST = 50

# Same names and categories as Topics.kt.
TOPICS = {
    "News": ["news"], "Comedy": ["comedy"], "True Crime": ["true crime"], "Technology": ["technology"],
    "Business": ["business"], "Science": ["science"], "History": ["history"],
    "Health & Fitness": ["health", "fitness"], "Society & Culture": ["society", "culture"],
    "Sports": ["sports"], "Arts": ["arts"], "Kids & Family": ["kids", "family"], "Education": ["education"],
    "TV & Film": ["tv", "film"], "Music": ["music"], "Leisure": ["leisure"],
}


def report(title, lines):
    """Shows a section in the log and as a note on the run."""
    text = "\n".join(lines)
    print("## %s\n%s\n" % (title, text), flush=True)
    safe = text.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print("::notice title=%s::%s" % (title, safe[:30_000]))


db = sqlite3.connect("file:%s?mode=ro" % DATABASE, uri=True)
db.row_factory = sqlite3.Row
db.text_factory = lambda raw: raw.decode("utf-8", "replace")
table = "podcasts"
columns = [row["name"] for row in db.execute("PRAGMA table_info(%s)" % table)]
categories = [c for c in columns if re.fullmatch(r"category\d+", c)]
newest = db.execute("SELECT max(newestItemPubdate) FROM %s WHERE newestItemPubdate < ?" % table,
                    (int(time.time()),)).fetchone()[0]

scores = collections.Counter()
priorities = collections.Counter()
shows, total = [], 0
for row in db.execute("SELECT * FROM %s" % table):
    total += 1
    score = row["popularityScore"] or 0
    scores[score] += 1
    priorities[row["priority"] if "priority" in columns else None] += 1
    if not (row["language"] or "").lower().startswith(LANGUAGE):
        continue
    if row["dead"] or ("duplicateOf" in columns and row["duplicateOf"]):
        continue
    published = row["newestItemPubdate"] or 0
    if not newest - ACTIVE_DAYS * 86_400 <= published <= newest:
        continue
    if score <= 0:
        continue
    shows.append({
        "title": (row["title"] or "").strip(), "author": (row["itunesAuthor"] or "").strip(),
        "feed": row["url"], "image": row["imageUrl"] or "", "itunesId": row["itunesId"] or 0,
        "categories": [row[c] for c in categories if row[c]], "score": score,
        "priority": row["priority"] if "priority" in columns else None,
        "episodes": row["episodeCount"] or 0, "newest": published,
    })


def ranked(wanted=None):
    """The best-scoring shows, one for each title and host, optionally within some categories."""
    picked, seen = [], set()
    for show in shows:
        if wanted and not any(c.lower() in wanted for c in show["categories"]):
            continue
        key = re.sub(r"\W+", "", (show["title"] + show["author"]).lower())
        if not show["title"] or key in seen:
            continue
        seen.add(key)
        picked.append(show)
        if len(picked) == PER_LIST:
            break
    return picked


shows.sort(key=lambda s: (-s["score"], -(s["priority"] or 0), -s["newest"]))
charts = {"Popular": ranked(), **{name: ranked(set(words)) for name, words in TOPICS.items()}}
with open(OUTPUT, "w") as out:
    json.dump({"made": int(time.time()), "lists": charts}, out, ensure_ascii=False, separators=(",", ":"))


def line(number, show):
    return "%d. %s — %s [score %s, %s]" % (number, show["title"][:60], show["author"][:30], show["score"],
                                           "/".join(show["categories"][:3]))


report("Database", [
    "%d shows; %d usable after filtering" % (total, len(shows)),
    "newest episode: " + time.strftime("%Y-%m-%d", time.gmtime(newest)),
    "columns: " + ", ".join(columns),
    "scores (score: shows): " + ", ".join("%s: %d" % item for item in sorted(scores.items(), reverse=True)[:40]),
    "priorities: " + ", ".join("%s: %d" % item for item in priorities.most_common(12)),
    "usable shows per score: " + ", ".join(
        "%s: %d" % item for item in sorted(collections.Counter(s["score"] for s in shows).items(), reverse=True)[:30]),
])
report("Popular", [line(n, s) for n, s in enumerate(charts["Popular"], 1)])
names = list(TOPICS)
for start in range(0, len(names), 4):
    lines = []
    for name in names[start:start + 4]:
        lines += ["", name.upper()] + [line(n, s) for n, s in enumerate(charts[name][:12], 1)]
    report("Topics %d" % (start // 4 + 1), lines)
