#!/usr/bin/env python3
"""Uses the app on an emulator the way a person would, and fails if it crashes or a step goes wrong.

It serves its own small podcast feed, so playback, progress and downloads are checked without
depending on anyone's server. Whether the real directory answers is reported, but doesn't fail the
check. Screenshots go to the folder given as the second argument.

Usage: walkthrough.py APK SCREENSHOT_FOLDER
"""
import http.server
import os
import re
import subprocess
import sys
import threading
import time
import wave
import xml.etree.ElementTree as ET
from functools import partial

APK, SHOTS = sys.argv[1], sys.argv[2]
PACKAGE = "app.listen.podcast"
ACTIVITY = PACKAGE + "/.MainActivity"
SITE = os.path.join(SHOTS, "..", "walkthrough-site")
FEED = "http://10.0.2.2:8123/feed.xml"  # 10.0.2.2 is the computer running the emulator.
log, problems = [], []


def adb(*args, binary=False):
    done = subprocess.run(["adb", *args], capture_output=True, timeout=120)
    return done.stdout if binary else done.stdout.decode(errors="replace")


def shell(command):
    return adb("shell", command)


def note(text):
    log.append(text)
    print(text, flush=True)


def check(good, text):
    note(("ok: " if good else "FAILED: ") + text)
    if not good:
        problems.append(text)
        shot("failed-%d" % len(problems))
        note("   on screen: " + " | ".join(words()[:25]))
    return good


def shot(name):
    with open(os.path.join(SHOTS, name + ".png"), "wb") as out:
        out.write(adb("exec-out", "screencap", "-p", binary=True))


def nodes():
    """Everything on screen with its text. Reading can fail while something moves, so it retries."""
    for _ in range(6):
        shell("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
        try:
            return list(ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml")).iter("node"))
        except ET.ParseError:
            time.sleep(1)
    return []


def words():
    return [t for n in nodes() for t in (n.get("text"), n.get("content-desc")) if t]


def find(text, exact=True, last=False):
    hits = []
    for n in nodes():
        for value in (n.get("text") or "", n.get("content-desc") or ""):
            if value == text or (not exact and text in value):
                x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds")))
                if x2 > x1 and y2 > y1:
                    hits.append(((x1 + x2) // 2, (y1 + y2) // 2))
    return (hits[-1] if last else hits[0]) if hits else None


def wait_for(text, seconds=20, exact=True):
    end = time.time() + seconds
    while time.time() < end:
        if find(text, exact):
            return True
        time.sleep(1)
    return False


def tap(text, seconds=15, exact=True, last=False):
    if not wait_for(text, seconds, exact):
        return check(False, "tap \"%s\"" % text)
    spot = find(text, exact, last)
    if spot:
        shell("input tap %d %d" % spot)
    time.sleep(2)
    return True


def back():
    shell("input keyevent KEYCODE_BACK")
    time.sleep(2)


def home():
    """Back to the Home tab from wherever we are."""
    for _ in range(4):
        if wait_for("Library", 2):
            break
        back()
    tap("Home")
    time.sleep(3)


def player():
    """The app's media session: (playing, position in ms)."""
    dump = shell("dumpsys media_session")
    part = dump[dump.find("package=" + PACKAGE):]
    state = re.search(r"state=PlaybackState \{state=(\w+)(?:\((\d)\))?, position=(-?\d+)", part)
    if not state or "package=" + PACKAGE not in dump:
        return False, -1
    playing = state[1] == "PLAYING" or state[1] == "3" or state[2] == "3"
    return playing, int(state[3])


def settle():
    """Lets a freshly started emulator catch up, and clears its own "System UI isn't responding" message."""
    shell("settings put global hide_error_dialogs 1")
    time.sleep(30)
    for _ in range(6):
        if not find("isn't responding", exact=False):
            return
        spot = find("Wait")
        if spot:
            shell("input tap %d %d" % spot)
        time.sleep(15)


def crashed():
    text = adb("logcat", "-d", "-b", "crash")
    return text if "Process: " + PACKAGE in text else ""


class Files(http.server.SimpleHTTPRequestHandler):
    """A web server that can also send part of a file, which players need for skipping."""

    def send_head(self):
        path = self.translate_path(self.path)
        wanted = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if not wanted or not os.path.isfile(path):
            return super().send_head()
        size = os.path.getsize(path)
        start = int(wanted[1])
        end = min(int(wanted[2] or size - 1), size - 1)
        if start >= size:
            self.send_error(416)
            return None
        source = open(path, "rb")
        source.seek(start)
        self.send_response(206)
        self.send_header("Content-Type", self.guess_type(path))
        self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        return source

    def copyfile(self, source, outputfile):
        try:
            super().copyfile(source, outputfile)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def log_message(self, *args):
        pass


def serve():
    os.makedirs(SITE, exist_ok=True)
    for name in ("one", "two"):
        with wave.open(os.path.join(SITE, name + " [a].wav"), "wb") as sound:
            sound.setnchannels(1)
            sound.setsampwidth(1)
            sound.setframerate(8000)
            sound.writeframes(bytes([128]) * 8000 * 600)
    item = """<item><title>{0}</title><guid>{1}</guid><pubDate>Tue, {2} Dec 2026 10:00:00 EST</pubDate>
      <itunes:duration>10:00</itunes:duration><description>Notes about {0}.</description>
      <enclosure url="http://10.0.2.2:8123/{1} [a].wav" type="audio/wav"/></item>"""
    with open(os.path.join(SITE, "feed.xml"), "w") as feed:
        feed.write("""<?xml version="1.0"?><rss version="2.0"
          xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>Test Show</title>
          <itunes:author>Test Host</itunes:author><description>A show for testing.</description>%s%s
          </channel></rss>""" % (item.format("Second Story", "two", 2), item.format("First Story", "one", 1)))
    with open(os.path.join(SITE, "feed.xml")) as feed, open(os.path.join(SITE, "other.xml"), "w") as other:
        other.write(feed.read().replace("Test Show", "Other Show").replace("First Story", "Third Story"))
    start_server()


def start_server():
    server = http.server.ThreadingHTTPServer(("", 8123), partial(Files, directory=SITE))
    threading.Thread(target=server.serve_forever, daemon=True).start()


def pick_list(path):
    """Chooses the subscription list at [path] in Android's file picker, starting from the Library tab."""
    adb("push", path, "/sdcard/Download/podcasts.opml")
    tap("Library")
    tap("Settings")
    for _ in range(3):
        if find("Import subscriptions"):
            break
        shell("input swipe 540 1700 540 700 300")
        time.sleep(2)
    tap("Import subscriptions")
    time.sleep(3)
    if not wait_for("podcasts.opml", 8):
        tap("Show roots")
        tap("Downloads", last=True)
    shot("file-picker")
    tap("podcasts.opml")


def import_list():
    """Imports a subscription list, as someone switching apps would."""
    path = os.path.join(SITE, "podcasts.opml")
    with open(path, "w") as out:
        out.write('<opml version="1.0"><body><outline text="Folder">'
                  '<outline type="rss" text="Imported" xmlUrl="http://10.0.2.2:8123/other.xml?a=1&b=2"/>'
                  '<outline type="rss" text="Test Show" xmlUrl="%s"/></outline></body></opml>' % FEED)
    pick_list(path)
    check(wait_for("Added 1 show", 8), "importing follows only the show that is new")
    back()
    check(wait_for("Other Show", 20), "the imported show's details are read from its feed")
    shot("library")


def walk():
    settle()
    note(adb("install", "-r", APK).strip())
    adb("logcat", "-c")
    shell("am start -W -n " + ACTIVITY)
    if not check(wait_for("Search podcasts", 90), "the app opens on Home"):
        return
    time.sleep(8)
    shot("home-empty")
    tap("Explore")
    time.sleep(12)
    shot("explore")
    note("well-known shows: " + ("loaded" if find("Well known") and find("Show all") else "not loaded"))
    note("directory: " + ("topics loaded from Podcast Index" if find("Show all") else
                          "no shows; on screen: " + " | ".join(words()[:12])))
    tap("Library")
    check(wait_for("History"), "Library shows its shortcuts")
    tap("Home")
    tap("Settings")
    check(wait_for("Appearance"), "Settings opens")
    shot("settings")
    back()

    tap("Search podcasts")
    time.sleep(2)
    shell("input text '%s'" % FEED)
    time.sleep(2)
    tap("Add RSS feed")
    check(wait_for("Test Host", 30, exact=False), "a pasted feed opens its show")
    tap("Subscribe")
    check(wait_for("Subscribed"), "the show can be followed")
    shot("show")
    home()
    check(wait_for("Your shows"), "Home shows the followed show")
    tap("Library")
    tap("Test Show")
    check(wait_for("Subscribed"), "the show opens from Library")

    shell("input swipe 540 1700 540 700 300")
    time.sleep(2)
    tap("First Story")
    check(wait_for("Notes about First Story."), "an episode's page shows its notes")
    shot("episode")
    tap("Play", last=False)
    time.sleep(10)
    playing, at = player()
    check(playing and at > 2000, "an episode with an untidy link plays (at %d ms)" % at)
    tap("Skip back", last=True)
    back()
    tap("Second Story")
    check(player()[0], "opening another episode leaves the first one playing")
    back()

    tap("First Story", last=True)
    check(wait_for("Now playing"), "the mini player opens Now playing")
    shot("player")
    tap("Skip forward 30 seconds")
    time.sleep(3)
    check(player()[1] > 30_000, "skipping forward works (at %d ms)" % player()[1])
    tap("Sleep timer")
    check(wait_for("End of this episode"), "the sleep timer opens")
    tap("Cancel")
    tap("Queue")
    check(wait_for("Up next"), "the queue opens")
    back()
    home()
    check(bool(find("Continue listening")), "Home shows what was just played without scrolling")
    shot("home-after-playing")

    # The same for the row itself: the second episode must be the first card, fully in view.
    tap("Library")
    tap("Test Show")
    wait_for("Subscribed")
    shell("input swipe 540 1700 540 700 300")
    time.sleep(2)
    tap("Second Story")
    tap("Play")
    time.sleep(5)
    tap("Second Story", last=True)
    wait_for("Now playing")
    tap("Skip forward 30 seconds")
    time.sleep(8)
    home()
    cards = [n for n in nodes() if n.get("text") in ("First Story", "Second Story")]
    check(bool(cards) and cards[0].get("text") == "Second Story", "the newest episode comes first in its row")
    shot("home-after-second")
    tap("Library")
    tap("Test Show")
    wait_for("Subscribed")
    shell("input swipe 540 1700 540 700 300")
    time.sleep(2)
    tap("First Story")
    tap("Resume")
    time.sleep(6)
    home()

    # Swipe the app away while it plays, stop it a little later, and see where it carries on.
    task = re.search(r"taskId=(\d+)[^\n]*" + PACKAGE, shell("am stack list")) or \
        re.search(r"#(\d+)[^\n]*" + PACKAGE, shell("dumpsys activity activities"))
    if task:
        shell("am stack remove " + task[1])
    time.sleep(12)
    playing, at = player()
    check(playing, "playback carries on after the app is swiped away (at %d ms)" % at)
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    time.sleep(2)
    stopped = player()[1]
    shell("am force-stop " + PACKAGE)
    shell("am start -W -n " + ACTIVITY)
    check(wait_for("Continue listening", 30), "Home offers to carry on")
    shot("home")
    shell("input swipe 540 1000 540 1001 50")
    tap("First Story")
    check(wait_for("Resume"), "the episode can be resumed")
    tap("Resume")
    time.sleep(6)
    playing, at = player()
    check(playing and at >= stopped - 2_000 > 20_000, "it resumes at %d ms, having stopped at %d ms" % (at, stopped))
    tap("Pause")

    tap("Download")
    back()
    import_list()
    tap("Library")
    tap("Downloads")
    note("download: " + " | ".join(words()[:12]))
    shot("downloads")


def annotate(kind, title, text):
    text = text.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print("::%s title=%s::%s" % (kind, title, text[:60_000]))


def main():
    os.makedirs(SHOTS, exist_ok=True)
    serve()
    try:
        walk()
    except Exception as error:  # Report it with the rest rather than losing the log.
        problems.append("walk-through stopped: %r" % error)
    crash = crashed()
    alive = bool(shell("pidof " + PACKAGE).strip())
    if crash or not alive:
        problems.append("the app crashed" if crash else "the app is not running at the end")

    annotate("notice", "Walk-through", "\n".join(log))
    if problems:
        annotate("error", "Walk-through", "\n".join(problems) + "\n" + crash[:6000])
        sys.exit(1)


if __name__ == "__main__":
    main()
