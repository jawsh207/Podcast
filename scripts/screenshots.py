#!/usr/bin/env python3
"""Takes the store pictures on an emulator: fills the app with made-up shows and saves each screen.

The shows and their covers (scripts/demo) are invented for this, so the pictures don't borrow anyone's
artwork. Only Explore is live: it lists real shows, as it does for everyone.

Usage: screenshots.py APK PICTURE_FOLDER
"""
import os
import re
import shutil
import sys
import time
import wave
from datetime import datetime, timedelta, timezone
from email.utils import format_datetime
from xml.sax.saxutils import escape

from walkthrough import (ACTIVITY, APK, PACKAGE, SHOTS, SITE, adb, annotate, back, check, home, log, nodes, note,
                         pick_list, problems, settle, shell, shot, start_server, tap, wait_for)

HERE = os.path.dirname(os.path.abspath(__file__))
WEB = "http://10.0.2.2:8123/"

# file name: (title, host, category, about, [(episode, minutes, hours ago, notes)])
SHOWS = {
    "tram": ("The Last Tram Home", "Odile Marsh", "Fiction",
             "Short stories that begin at the terminus and end somewhere else. New every Tuesday night.", [
                 ("The Conductor Who Kept Umbrellas", 38, 5,
                  "Every umbrella left on the number 9 ends up in the same locker. Tonight somebody comes to "
                  "collect one that nobody has handed in yet."),
                 ("A Ticket to Harbour Street", 34, 173, "The stop was closed in 1961. The tram still slows down."),
                 ("Two Seats Facing Backwards", 41, 341, "A couple meet again on the route where they parted."),
                 ("Snow on the Line", 29, 509, "Four strangers, one heater and a very long night."),
             ]),
    "moons": ("Eleven Moons Out", "Dr. Ines Okafor", "Science",
              "A slow tour of the outer planets, one small world at a time.", [
                  ("The Moon That Orbits Backwards", 46, 20, "How Triton was captured, and where it is heading."),
                  ("An Ocean Under the Ice", 52, 188, "What the plumes of Enceladus are made of."),
                  ("Why Saturn Is Losing Its Rings", 44, 356, "Ring rain, and how long the view will last."),
              ]),
    "saltmarsh": ("Saltmarsh Radio", "Wren Halloran", "Nature",
                  "Field recordings and quiet conversations from the edge of the tide.", [
                      ("Counting Curlews Before Dawn", 27, 9, "Out on the mud with a torch, a flask and a clicker."),
                      ("The Sound a Creek Makes", 31, 177, "Half an hour of one tide coming in."),
                  ]),
    "teacup": ("Teacup Physics", "Joss and Priya", "Education",
               "Big ideas, explained before the tea goes cold.", [
                   ("Why Does Toast Land Butter Down?", 18, 28, "It isn't bad luck. It's the height of your table."),
                   ("The Coffee Ring Mystery", 21, 196, "Why a spill dries darkest at its edge."),
               ]),
    "allotment": ("Allotment Nine", "Bea Thornbury", "Home & Garden",
                  "A year on one small plot, weeds and all.", [
                      ("What to Do in December", 24, 50, "Not much, happily. Sharpen things and order seeds."),
                      ("The Great Carrot Argument", 33, 218, "Two neighbours, one prize, no agreement."),
                  ]),
    "atlases": ("Paper Atlases", "Tomas Lindqvist", "History",
                "Stories hidden in old maps, and the people who drew them.", [
                    ("The Island That Was Never There", 49, 74, "It stayed on the charts for two hundred years."),
                    ("Mapping a City by Smell", 36, 242, "One walker, one notebook, forty-one streets."),
                ]),
}

# The episodes left part way through, in the order they're played: (show, episode number, how far).
STARTED = [("teacup", 0, 0.7), ("moons", 0, 0.45), ("tram", 0, 0.32)]


def build_site():
    os.makedirs(SITE, exist_ok=True)
    now = datetime.now(timezone.utc)
    started = {(show, number) for show, number, _ in STARTED}
    for key, (title, host, category, about, episodes) in SHOWS.items():
        shutil.copy(os.path.join(HERE, "demo", key + ".jpg"), SITE)
        items = []
        for number, (name, minutes, hours, notes) in enumerate(episodes):
            sound = "quiet.wav"
            if (key, number) in started:
                sound = "%s-%d.wav" % (key, number)
                silence(sound, minutes * 60 + 17 * number + 23)
            items.append("""<item><title>%s</title><guid>%s-%d</guid><pubDate>%s</pubDate>
              <itunes:duration>%d</itunes:duration><description>%s</description>
              <enclosure url="%s" type="audio/wav"/></item>""" % (
                escape(name), key, number, format_datetime(now - timedelta(hours=hours)), minutes * 60 + 23,
                escape(notes), WEB + sound))
        with open(os.path.join(SITE, key + ".xml"), "w") as feed:
            feed.write("""<?xml version="1.0"?><rss version="2.0"
              xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>%s</title>
              <itunes:author>%s</itunes:author><description>%s</description><itunes:category text="%s"/>
              <itunes:image href="%s%s.jpg"/>%s</channel></rss>""" % (
                escape(title), escape(host), escape(about), escape(category), WEB, key, "".join(items)))
    silence("quiet.wav", 600)
    with open(os.path.join(SITE, "podcasts.opml"), "w") as out:
        out.write('<opml version="1.0"><body>%s</body></opml>' % "".join(
            '<outline type="rss" text="%s" xmlUrl="%s%s.xml"/>' % (escape(show[0]), WEB, key)
            for key, show in SHOWS.items()))


def silence(name, seconds):
    with wave.open(os.path.join(SITE, name), "wb") as sound:
        sound.setnchannels(1)
        sound.setsampwidth(1)
        sound.setframerate(8000)
        sound.writeframes(bytes([128]) * 8000 * seconds)


def tidy_system_bars():
    """Gesture navigation, a full battery and signal, and no notification icons, as in store pictures."""
    settle()
    shell("cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural")
    shell("settings put global sysui_demo_allowed 1")
    settle()  # The system's own screens restart for this.
    for extra in ("enter", "clock -e hhmm 1000", "battery -e level 100 -e plugged false",
                  "network -e mobile hide", "network -e wifi show -e level 4 -e fully true",
                  "notifications -e visible false"):
        shell("am broadcast -p com.android.systemui -a com.android.systemui.demo -e command " + extra)
        time.sleep(1)


def seek(part):
    """Taps the seek bar [part] of the way along."""
    for node in nodes():
        if node.get("class") == "android.widget.SeekBar":
            x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", node.get("bounds")))
            shell("input tap %d %d" % (x1 + (x2 - x1) * part, (y1 + y2) // 2))
            time.sleep(2)
            return
    check(False, "find the seek bar")


def open_show(key):
    tap("Library")
    tap(SHOWS[key][0])
    check(wait_for(SHOWS[key][1], exact=False), SHOWS[key][0] + " opens")


def starts_with(episode):
    """Whether "Continue listening" is on screen with [episode] as its first card, fully in view."""
    seen = nodes()
    header = [n for n in seen if n.get("text") == "Continue listening"]
    cards = [n for n in seen if n.get("text") == episode]
    left = int(re.findall(r"-?\d+", cards[0].get("bounds"))[0]) if cards else -1
    return bool(header) and 30 < left < 120


def take():
    note(adb("install", "-r", APK).strip())
    shell("pm grant %s android.permission.POST_NOTIFICATIONS" % PACKAGE)
    shell("cmd uimode night no")
    tidy_system_bars()
    shell("am start -W -n " + ACTIVITY)
    if not check(wait_for("Search podcasts", 90), "the app opens"):
        return
    pick_list(os.path.join(SITE, "podcasts.opml"))
    check(wait_for("Added %d shows" % len(SHOWS), 10), "the shows are added")
    back()
    time.sleep(20)  # Every feed and cover is read.
    for key in ("saltmarsh", "allotment"):
        open_show(key)
        tap(SHOWS[key][4][0][0])
        tap("Download")
        home()

    for key, number, part in STARTED:
        episode = SHOWS[key][4][number][0]
        open_show(key)
        if not wait_for(episode, 3):
            shell("input swipe 540 1700 540 900 300")
            time.sleep(2)
        tap(episode)
        tap("Play")
        time.sleep(5)
        tap(episode, last=True)
        check(wait_for("Now playing"), episode + " plays")
        seek(part)
        time.sleep(8)  # Long enough for the position to be saved.
        if key != STARTED[-1][0]:
            home()
    shot("player")
    shell("cmd uimode night yes")
    time.sleep(5)
    shot("player-dark")
    shell("cmd uimode night no")
    time.sleep(5)
    home()
    check(starts_with(SHOWS[STARTED[-1][0]][4][0][0]), "Home starts with the episode played last")
    shot("home")
    shell("cmd uimode night yes")
    time.sleep(5)
    shot("home-dark")
    shell("cmd uimode night no")
    time.sleep(5)

    tap("Explore")
    time.sleep(20)
    shot("explore")
    open_show("tram")
    time.sleep(2)
    shot("show")
    tap("Playback")
    tap("1.25x")
    tap("30 sec")
    tap("15 sec", last=True)
    shot("show-playback")
    back()
    back()
    time.sleep(2)
    shot("library")
    tap("Settings")
    time.sleep(2)
    for _ in range(2):  # It opens where it was left.
        shell("input swipe 540 900 540 1900 200")
        time.sleep(1)
    shot("settings")


if __name__ == "__main__":
    os.makedirs(SHOTS, exist_ok=True)
    build_site()
    start_server()
    try:
        take()
    except Exception as error:  # The pictures taken so far are still worth looking at.
        problems.append("stopped: %r" % error)
    annotate("notice", "Screenshots", "\n".join(log))
    if problems:
        annotate("error", "Screenshots", "\n".join(problems))
        sys.exit(1)
