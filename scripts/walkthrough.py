#!/usr/bin/env python3
"""Uses the app on an emulator the way a person would, and fails if it crashes or a step goes wrong.

It serves its own small podcast feed, so playback, progress and downloads are checked without
depending on anyone's server. Whether the real directory answers is reported, but doesn't fail the
check. Screenshots go to the folder given as the second argument.

Usage: walkthrough.py APK SCREENSHOT_FOLDER [PART...]

A PART is the name of one of the functions in PARTS, to try only those after a short start.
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
from datetime import datetime, timedelta, timezone
from email.utils import format_datetime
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


def box(node):
    return tuple(map(int, re.findall(r"-?\d+", node.get("bounds"))))


def in_row(title, label):
    """Where the button called [label] is on the row that says [title]."""
    seen = nodes()
    rows = [box(n) for n in seen if n.get("text") == title]
    if not rows:
        return None
    middle = (rows[-1][1] + rows[-1][3]) / 2
    buttons = [box(n) for n in seen if n.get("content-desc") == label]
    if not buttons:
        return None
    x1, y1, x2, y2 = min(buttons, key=lambda b: abs((b[1] + b[3]) / 2 - middle))
    return (x1 + x2) // 2, (y1 + y2) // 2


def tap_in_row(title, label):
    spot = in_row(title, label)
    if not spot:
        return check(False, "tap \"%s\" beside \"%s\"" % (label, title))
    shell("input tap %d %d" % spot)
    time.sleep(2)
    return True


def tap_any(*texts):
    """Taps whichever of [texts] is on screen; system screens word their buttons differently."""
    for _ in range(8):
        for text in texts:
            spot = find(text)
            if spot:
                shell("input tap %d %d" % spot)
                time.sleep(3)
                return True
        time.sleep(1)
    return check(False, "tap one of " + ", ".join(texts))


def scroll_to(text, swipes=14):
    """Scrolls until [text] is on screen, clear of the title bar and Android's own buttons."""
    if not find(text):
        for _ in range(4):  # Settings opens where it was left, which can be further down.
            shell("input swipe 540 900 540 1900 200")
            time.sleep(1)
    for _ in range(swipes):
        spot = find(text)
        if spot and 500 < spot[1] < 2000:
            return True
        # Slow swipes, so the list stops where the finger does.
        if spot and spot[1] <= 500:
            shell("input swipe 540 1000 540 1500 1000")
        else:
            shell("input swipe 540 1500 540 900 1000")
        time.sleep(1)
    return bool(find(text))


def up_next():
    """The queue, from top to bottom, once its sheet is open."""
    parts = [n for n in nodes() if re.fullmatch(r"Part \d+", n.get("text") or "")]
    top = find("Up next")
    return [n.get("text") for n in sorted(parts, key=lambda n: box(n)[1]) if top and box(n)[1] > top[1]]


def back():
    shell("input keyevent KEYCODE_BACK")
    time.sleep(2)


def home():
    """Back to the Home tab from wherever we are."""
    for _ in range(4):
        if wait_for("Explore", 2):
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


def id3_frame(name, body):
    return name + len(body).to_bytes(4, "big") + b"\0\0" + body


def silent_mp3(path, seconds, chapters):
    """Writes a silent MP3 with [chapters], (start in seconds, title), stored inside it."""
    tag = b""
    for number, (start, title) in enumerate(chapters):
        end = chapters[number + 1][0] if number + 1 < len(chapters) else seconds
        times = (start * 1000).to_bytes(4, "big") + (end * 1000).to_bytes(4, "big") + b"\xff" * 8
        tag += id3_frame(b"CHAP", b"c%d\0" % number + times + id3_frame(b"TIT2", b"\0" + title.encode()))
    size = bytes(len(tag) >> shift & 0x7F for shift in (21, 14, 7, 0))
    sound = bytes.fromhex("fffb1000") + bytes(100)  # One frame of silence at 32 kbit/s: 1152 samples.
    with open(path, "wb") as out:
        out.write(b"ID3\x03\0\0" + size + tag + sound * (seconds * 44100 // 1152))


def serve():
    os.makedirs(SITE, exist_ok=True)
    with wave.open(os.path.join(SITE, "one [a].wav"), "wb") as sound:
        sound.setnchannels(1)
        sound.setsampwidth(1)
        sound.setframerate(8000)
        sound.writeframes(bytes([128]) * 8000 * 600)
    with wave.open(os.path.join(SITE, "short [a].wav"), "wb") as sound:
        sound.setnchannels(1)
        sound.setsampwidth(1)
        sound.setframerate(8000)
        sound.writeframes(bytes([128]) * 8000 * 20)
    silent_mp3(os.path.join(SITE, "two [a].mp3"), 600, [(0, "Inside the file"), (300, "Later on")])
    with open(os.path.join(SITE, "one.json"), "w") as out:
        out.write('{"version":"1.2.0","chapters":[{"startTime":0,"title":"Opening words"},'
                  '{"startTime":120,"title":"The middle part"},{"startTime":500,"title":"Goodbye"}]}')
    item = """<item><title>{0}</title><guid>{1}</guid><pubDate>Tue, {2} Dec 2026 10:00:00 EST</pubDate>
      <itunes:duration>10:00</itunes:duration><description>Notes about {0}.</description>
      <enclosure url="http://10.0.2.2:8123/{1} [a].{3}" type="{4}"/>{5}</item>"""
    two = item.format("Second Story", "two", 2, "mp3", "audio/mpeg", "")
    one = item.format("First Story", "one", 1, "wav", "audio/wav",
                      '<podcast:chapters url="http://10.0.2.2:8123/one.json" type="application/json+chapters"/>')
    with open(os.path.join(SITE, "feed.xml"), "w") as feed:
        feed.write("""<?xml version="1.0"?><rss version="2.0"
          xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
          xmlns:podcast="https://podcastindex.org/namespace/1.0"><channel><title>Test Show</title>
          <itunes:author>Test Host</itunes:author><description>A show for testing.</description>%s%s
          </channel></rss>""" % (two, one))
    with open(os.path.join(SITE, "feed.xml")) as feed, open(os.path.join(SITE, "other.xml"), "w") as other:
        other.write(feed.read().replace("Test Show", "Other Show").replace("First Story", "Third Story"))
    with open(os.path.join(SITE, "long.xml"), "w") as feed:
        feed.write('<rss version="2.0"><channel><title>Long Show</title><author>Long Host</author>%s</channel></rss>' %
                   "".join('<item><title>Part %d</title><guid>part%d</guid><pubDate>%s</pubDate>'
                           '<enclosure url="http://10.0.2.2:8123/one [a].wav" type="audio/wav"/></item>' %
                           (number, number, format_datetime(datetime(2026, 1, 1, tzinfo=timezone.utc) + timedelta(days=number)))
                           for number in range(200, 0, -1)).replace("<item><title>Part 195<", """<item>
                           <title>Tiny Tale</title><guid>tiny</guid><pubDate>%s</pubDate>
                           <enclosure url="http://10.0.2.2:8123/short [a].wav" type="audio/wav"/></item>
                           <item><title>Part 195<""" % format_datetime(
                               datetime(2026, 1, 1, 12, tzinfo=timezone.utc) + timedelta(days=195))))
    with open(os.path.join(SITE, "feed.xml")) as feed, open(os.path.join(SITE, "named.xml"), "w") as named:
        named.write(feed.read().replace("Test Show", "Website Show"))
    with open(os.path.join(SITE, "site.html"), "w") as page:
        page.write('<html><head><link rel="alternate" type="application/rss+xml" href="/named.xml"></head>A show</html>')
    start_server()


def add_fresh_episode(title="Fresh Story", file="feed.xml"):
    """Publishes one more episode in a test feed, dated now."""
    path = os.path.join(SITE, file)
    with open(path) as feed:
        text = feed.read()
    fresh = ('<item><title>{0}</title><guid>{0}</guid><pubDate>%s</pubDate>'
             '<description>Notes about {0}.</description>'
             '<enclosure url="http://10.0.2.2:8123/one [a].wav" type="audio/wav"/></item>' %
             format_datetime(datetime.now(timezone.utc))).replace("{0}", title)
    with open(path, "w") as feed:
        feed.write(text.replace("<item>", fresh + "<item>", 1))


def start_server():
    server = http.server.ThreadingHTTPServer(("", 8123), partial(Files, directory=SITE))
    threading.Thread(target=server.serve_forever, daemon=True).start()


def pick_list(path):
    """Chooses the subscription list at [path] in Android's file picker, starting from the Library tab."""
    adb("push", path, "/sdcard/Download/podcasts.opml")
    tap("Library")
    pick_file("Import subscriptions", "podcasts.opml")


def pick_file(setting, name):
    """Taps a row in Settings that asks for a file, and chooses the one called [name]."""
    tap("Settings")
    scroll_to(setting, 10)
    tap(setting)
    time.sleep(3)
    if not wait_for(name, 8):
        tap("Show roots")
        tap("Downloads", last=True)
    shot("file-picker")
    tap(name)


def import_list(new=1):
    """Imports a subscription list, as someone switching apps would."""
    path = os.path.join(SITE, "podcasts.opml")
    with open(path, "w") as out:
        out.write('<opml version="1.0"><body><outline text="Folder">'
                  '<outline type="rss" text="Imported" xmlUrl="http://10.0.2.2:8123/other.xml?a=1&b=2"/>'
                  '<outline type="rss" text="Test Show" xmlUrl="%s"/></outline></body></opml>' % FEED)
    pick_list(path)
    check(wait_for("Added 1 show" if new == 1 else "Added %d shows" % new, 8), "importing follows only the show that is new")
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
    title, tall = find("Nothing for you yet"), int(re.findall(r"x(\d+)", shell("wm size"))[-1])
    check(bool(title) and 0.42 < title[1] / tall < 0.64, "Home says there's nothing yet, in the middle: %s of %d" % (title, tall))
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
    check(wait_for("Opening words", 10), "the player names the chapter from the feed's file")
    shot("player")
    tap("Opening words")
    check(wait_for("Goodbye"), "the chapters open")
    shot("chapters")
    tap("The middle part", last=True)
    back()
    check(player()[1] >= 120_000 and wait_for("The middle part"), "a chapter can be jumped to (at %d ms)" % player()[1])
    tap("Skip forward 30 seconds")
    time.sleep(3)
    check(player()[1] > 150_000, "skipping forward works (at %d ms)" % player()[1])
    tap("Sleep timer")
    check(wait_for("End of this episode"), "the sleep timer opens")
    tap("Cancel")
    tap("Queue")
    check(wait_for("Up next"), "the queue opens")
    back()
    # Down into the mini player and up out of it again, by dragging; then a tap while it may still
    # be shrinking, which must open it too.
    shell("input swipe 540 700 540 1900 400")
    time.sleep(3)
    check(not find("Now playing"), "dragging the player down shrinks it into the mini player")
    mini = find("First Story", last=True)
    if check(bool(mini), "the mini player is there"):
        shell("input swipe %d %d %d 700 500" % (mini + (mini[0],)))
        time.sleep(3)
        check(bool(find("Now playing")), "dragging the mini player up opens the player")
        shell("input swipe 540 700 540 1900 300; input tap %d %d" % mini)
        time.sleep(3)
        check(bool(find("Now playing")), "a tap on the mini player straight after opens the player")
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
    check(wait_for("Inside the file", 10), "the player names the chapter stored in an MP3")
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
    check(wait_for("Skip back", 10), "the player comes back with the episode it had")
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
    for part in PARTS:
        home()
        part()


def short_start():
    """Follows two shows and loads an episode, for trying single parts."""
    settle()
    note(adb("install", "-r", APK).strip())
    shell("am start -W -n " + ACTIVITY)
    if not check(wait_for("Search podcasts", 90), "the app opens on Home"):
        return
    import_list(2)
    home()
    tap("Library")
    tap("Other Show")
    shell("input swipe 540 1700 540 900 300")
    time.sleep(2)
    tap("Third Story")
    tap("Play")
    time.sleep(5)
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    for part in PARTS:
        if part.__name__ in sys.argv[3:]:
            home()
            part()


def queue():
    """Queues episodes, moves one, jumps ahead, and gets them back after the app was closed."""
    tap("Search podcasts")
    time.sleep(2)
    shell("input text 'http://10.0.2.2:8123/long.xml'")
    time.sleep(2)
    tap("Add RSS feed")
    check(wait_for("Part 200", 30), "the long show opens")
    shell("input swipe 540 1700 540 870 1500")
    time.sleep(2)
    for number in (200, 199, 198, 197):
        tap_in_row("Part %d" % number, "More options")
        tap("Play next" if number == 200 else "Add to queue")
    time.sleep(5)
    tap("Skip back", last=True)
    size = shell("wm size")
    note("screen: " + size.strip())
    spot = find("Skip back", last=True)
    shell("input tap %d %d" % (spot[0] - 400, spot[1]))
    wait_for("Now playing")
    tap("Queue")
    check(up_next() == ["Part 200", "Part 199", "Part 198", "Part 197"], "the queue is in order: %s" % up_next())
    start, end = in_row("Part 197", "Drag to reorder"), in_row("Part 200", "Drag to reorder")
    if check(bool(start and end), "the queue has handles"):
        shell("input swipe %d %d %d %d 2500" % (start[0], start[1], end[0], end[1] - 20))
        time.sleep(2)
    check(up_next() == ["Part 197", "Part 200", "Part 199", "Part 198"], "a row can be dragged to the top: %s" % up_next())
    shot("queue")
    tap("Part 199", last=True)
    time.sleep(5)
    check(up_next() == ["Part 197", "Part 200", "Part 198"], "jumping ahead keeps the others: %s" % up_next())
    back()
    time.sleep(6)
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    time.sleep(2)
    shell("am force-stop " + PACKAGE)
    shell("am start -W -n " + ACTIVITY)
    check(wait_for("Part 199", 30), "the queue's episode is back after a restart")
    time.sleep(3)
    spot = find("Skip back", last=True)
    shell("input tap %d %d" % (spot[0] - 400, spot[1]))
    wait_for("Now playing")
    tap("Queue")
    check(up_next() == ["Part 197", "Part 200", "Part 198"], "and so is the rest: %s" % up_next())
    back()
    home()
    # The mini player's X, and taking it back.
    tap("Close player")
    check(not find("Skip back"), "the X closes the mini player")
    tap("Undo", 5)
    if check(wait_for("Part 199", 10) and wait_for("Skip back", 5), "Undo brings the player back"):
        spot = find("Skip back", last=True)
        shell("input tap %d %d" % (spot[0] - 400, spot[1]))
        wait_for("Now playing")
        tap("Queue")
        check(up_next() == ["Part 197", "Part 200", "Part 198"], "with its queue: %s" % up_next())
        back()
    home()

    # A headset's play button, with the app closed by Android rather than by force.
    task = re.search(r"taskId=(\d+)[^\n]*" + PACKAGE, shell("am stack list"))
    shell("input keyevent KEYCODE_HOME")
    if task:
        shell("am stack remove " + task[1])
    time.sleep(3)
    shell("am kill " + PACKAGE)
    time.sleep(2)
    note("app running before the headset button: " + (shell("pidof " + PACKAGE).strip() or "no"))
    shell("input keyevent KEYCODE_MEDIA_PLAY")
    time.sleep(8)
    check(player()[0], "a headset's play button carries on after the app was closed")
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    shell("am start -W -n " + ACTIVITY)
    wait_for("Search podcasts", 30)


def older_episodes():
    """A show's episodes beyond the ones that are kept."""
    home()
    tap("Search podcasts")
    time.sleep(2)
    shell("input text 'http://10.0.2.2:8123/long.xml'")
    time.sleep(2)
    tap("Add RSS feed")
    wait_for("Part 200", 30)
    for _ in range(60):
        if find("Show older episodes"):
            break
        for _ in range(3):
            shell("input swipe 540 1700 540 500 80")
        time.sleep(1)
    tap("Show older episodes")
    check(wait_for("Part 50", 20), "a show's older episodes can be shown")
    tap("Part 50")
    check(wait_for("Long Show"), "an older episode opens")
    tap("Play")
    time.sleep(6)
    check(player()[0], "an older episode plays")
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    back()


def seek_to(part):
    """Taps the player's seek bar at [part] (0 to 1) of its length."""
    bars = [box(n) for n in nodes() if n.get("class") == "android.widget.SeekBar"]
    if not check(bool(bars), "the player has a seek bar"):
        return
    x1, y1, x2, y2 = bars[0]
    shell("input tap %d %d" % (x1 + (x2 - x1) * part, (y1 + y2) // 2))
    time.sleep(2)


def loaded():
    """The title of the episode in the player, from Android's media session."""
    dump = shell("dumpsys media_session")
    title = re.search(r"description=([^,\n]*)", dump[dump.find("package=" + PACKAGE):])
    return title[1].strip() if title else ""


def per_show():
    """Gives a show its own speed and skips its intro and outro. It leaves the show's next episode paused."""
    home()
    tap("Search podcasts")
    time.sleep(2)
    shell("input text 'http://10.0.2.2:8123/long.xml'")
    time.sleep(2)
    tap("Add RSS feed")
    wait_for("Part 200", 30)
    tap("Playback")
    check(wait_for("Playback for this show"), "a show's playback settings open")
    tap("1.5x")
    tap("30 sec")
    tap("45 sec", last=True)
    shot("show-playback")
    back()
    for _ in range(4):
        if find("Tiny Tale"):
            break
        shell("input swipe 540 1600 540 900 1500")
        time.sleep(1)
    # Its feed gives no length, and it's shorter than the intro: it has to play from the start.
    tap("Tiny Tale")
    tap("Play")
    time.sleep(3)
    playing, at = player()
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    check(playing and 0 <= at < 20_000 and loaded() == "Tiny Tale", "an episode shorter than the intro plays whole (at %d ms)" % at)
    back()
    tap("Part 196")
    tap("Play")
    time.sleep(6)
    playing, at = player()
    check(playing and 30_000 < at < 60_000, "an episode starts after its show's intro (at %d ms)" % at)
    tap("Part 196", last=True)
    wait_for("Now playing")
    check(wait_for("Playback speed 1.5x", 5), "the show plays at its own speed")
    tap("Queue")
    following = up_next()
    back()
    seek_to(0.95)
    time.sleep(3)
    playing, at = player()
    check(playing and at > 555_000 and loaded() == "Part 196", "going into the outro by hand plays it (at %d ms of %s)" % (at, loaded()))
    seek_to(0.85)
    note("moved to %d ms, with %s up next" % (player()[1], following))
    if check(bool(following), "there's an episode up next"):
        # Played to its real end, the episode would need half a minute more than this.
        end = time.time() + 35
        while time.time() < end and loaded() != following[0]:
            time.sleep(1)
        check(loaded() == following[0], "the outro is skipped for the next episode: %s" % loaded())
        time.sleep(3)
        playing, at = player()
        check(playing and 30_000 <= at < 90_000, "which starts after its own intro (at %d ms)" % at)
    shell("input keyevent KEYCODE_MEDIA_PAUSE")
    home()


def skip_silence():
    """The test episodes are nothing but silence, so with that skipped they're over in no time."""
    tap("Settings")
    scroll_to("Skip silence")
    tap("Skip silence")
    shot("skip-silence")
    back()
    title, start = loaded(), player()[1]
    tap("Play", last=True)
    at, moved = start, False
    for _ in range(10):
        time.sleep(1)
        at = player()[1]
        moved = moved or at > start + 30_000 or loaded() != title
    check(moved, "silence is skipped (from %d to %d ms of %s)" % (start, at, title))
    shell("input keyevent KEYCODE_MEDIA_PAUSE")


def follow_and_undo():
    home()
    tap("Library")
    tap("Other Show")
    tap("Subscribed")
    shot("undo")
    tap("Undo", 5)  # It's only there for ten seconds.
    check(wait_for("Subscribed", 5), "undo follows the show again")


def export_list():
    home()
    tap("Settings")
    scroll_to("Export subscriptions")
    shell("rm -f /sdcard/Download/*.opml")
    tap("Export subscriptions")
    time.sleep(2)
    shot("export")
    tap_any("SAVE", "Save")
    check(wait_for("Exported 2 shows", 8), "the subscriptions are exported")
    saved = shell("cat /sdcard/Download/*.opml /sdcard/Documents/*.opml /sdcard/*.opml 2>/dev/null")
    check("Test Show" in saved and "other.xml?a=1&amp;b=2" in saved, "the file has the shows: %s" % saved[:400])


def add_widget():
    """Adds the widget the usual way: hold the home screen, then pick it from the launcher's list."""
    shell("input keyevent KEYCODE_HOME")
    time.sleep(3)
    shell("input swipe 540 900 540 900 1500")
    time.sleep(2)
    tap_any("Widgets")
    time.sleep(3)
    for _ in range(8):  # The list is in alphabetical order.
        if find("Podcast"):
            break
        shell("input swipe 540 1900 540 1300 400")
        time.sleep(1)
    tap("Podcast")
    time.sleep(2)
    shell("input swipe 540 1900 540 1200 500")  # Its preview opens below the edge of the list.
    time.sleep(2)
    shot("widget-list")
    note("widget list: " + " | ".join(words()[:40]))
    spot = find("Player widget,", exact=False)
    if not check(bool(spot), "the launcher lists the widget"):
        return
    shell("input tap %d %d" % spot)
    time.sleep(2)
    note("after a tap: " + " | ".join(words()[:40]))
    add = find("Add") or find("ADD")
    if add:
        shell("input tap %d %d" % add)
    else:
        shell("input draganddrop %d %d 540 900 3000" % spot)
    time.sleep(4)
    shell("input keyevent KEYCODE_HOME")
    time.sleep(3)


def widget():
    """Adds the widget from the launcher and plays from it."""
    add_widget()
    note("home screen: " + " | ".join(words()[:20]))
    check(bool(find("Skip back")), "the widget shows what's loaded")
    shot("widget-paused")
    tap("Play")
    time.sleep(20)
    check(player()[0], "the widget starts playback")
    shot("widget-playing")
    at = player()[1]
    tap("Skip back")
    now = player()[1]
    check(now < at, "the widget skips back (from %d to %d ms)" % (at, now))
    tap("Pause")
    time.sleep(3)
    check(not player()[0], "the widget pauses")
    shell("am kill " + PACKAGE)
    time.sleep(3)
    tap("Play")
    time.sleep(9)
    check(player()[0], "the widget starts playback when the app isn't running")
    shell("input keyevent KEYCODE_MEDIA_PAUSE")


def notification():
    """Turns notifications on and gets one for an episode that has just come out."""
    shell("am start -W -n " + ACTIVITY)
    wait_for("Search podcasts", 30)
    home()
    tap("Settings")
    scroll_to("New-episode notifications")
    add_fresh_episode()
    tap("New-episode notifications")
    tap_any("Allow", "ALLOW")
    for _ in range(30):
        shown = "Fresh Story" in shell("dumpsys notification --noredact")
        if shown:
            break
        time.sleep(2)
    check(shown, "a new episode is announced")
    shell("cmd statusbar expand-notifications")
    time.sleep(3)
    shot("notification")
    tap("Fresh Story")
    check(wait_for("Notes about Fresh Story."), "its notification opens the episode")


def wait_for_download(title, seconds=40):
    """Opens Downloads and waits for [title] to be there with its file complete."""
    home()
    tap("Library")
    tap("Downloads")
    for _ in range(seconds // 3):
        if find(title) and in_row(title, "Downloaded"):
            return True
        time.sleep(3)
    return False


def auto_download():
    """Downloads a chosen show's new episode by itself, and deletes it once it has been played."""
    tap("Library")
    tap("Other Show")
    tap("Download new episodes")
    time.sleep(2)
    shot("auto-download")
    home()
    add_fresh_episode("Extra Story", "other.xml")
    tap("Library")
    tap("Other Show")
    shell("input swipe 540 900 540 1900 400")  # Pull to refresh.
    check(wait_for("Extra Story", 20), "the show's new episode appears")
    check(wait_for_download("Extra Story"), "a new episode downloads by itself")
    shot("auto-downloaded")
    home()
    tap("Settings")
    scroll_to("Delete finished downloads", 10)
    tap("Delete finished downloads")
    home()
    tap("Library")
    tap("Downloads")
    check(bool(find("Extra Story")), "an unplayed download stays")
    tap_in_row("Extra Story", "More options")
    tap("Mark played")
    time.sleep(4)
    check(not find("Extra Story"), "a finished download is deleted")


def links():
    """Opens shows from a subscribe link and from a web page shared by another app."""
    shell("am start -W -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d feed://10.0.2.2:8123/long.xml")
    check(wait_for("Long Host", 40, exact=False), "a subscribe link opens its show")
    shot("link")
    shell("am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "
          "\"'Try this: http://10.0.2.2:8123/site.html'\" -n " + ACTIVITY)
    check(wait_for("Website Show", 40), "a shared web page opens the show it names")
    check(bool(find("Subscribe")), "opening a link doesn't follow the show")
    shell("am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "
          "\"'No link here'\" -n " + ACTIVITY)
    check(wait_for("There's no podcast link in that.", 8), "text without a link says so")
    home()


def backup():
    """Backs everything up, empties the app, and gets it all back."""
    tap("Home")
    shell("rm -f /sdcard/Download/podcast-backup*")
    tap("Settings")
    scroll_to("Back up everything", 10)
    tap("Back up everything")
    time.sleep(2)
    tap_any("SAVE", "Save")
    check(wait_for("Backed up, with 2 shows", 8), "a backup is saved")
    name = shell("ls /sdcard/Download | grep podcast-backup").strip()
    saved = shell("cat /sdcard/Download/" + name)
    check('"Other Show"' in saved and '"queue":[{' in saved, "it has the shows and the queue (%s, %d bytes)" % (name, len(saved)))
    queued = re.search(r'"queue":\[\{.*?"title":"([^"]+)"', saved)
    shell("pm clear " + PACKAGE)
    shell("am start -W -n " + ACTIVITY)
    wait_for("Search podcasts", 60)
    check(not find("Continue listening"), "the app starts empty")
    pick_file("Restore a backup", name)
    check(wait_for("Restore this backup?", 10), "restoring asks first")
    shot("restore")
    tap("Restore")
    check(wait_for("Your backup is restored.", 10), "the backup is restored")
    time.sleep(8)
    back()
    home()
    check(bool(find("Skip back")) and bool(queued and find(queued[1])), "the player has its episode back")
    tap("Library")
    check(bool(find("Other Show") and find("Test Show")), "the shows are back")
    shot("restored")
    tap("Test Show")
    check(wait_for("Second Story", 20), "their episodes are read again")
    home()


# Notifications come before automatic downloads: whichever is first starts the background check at once.
# Skipping silence comes last, since it runs through the queue.
PARTS = [queue, older_episodes, per_show, follow_and_undo, export_list, widget, notification, auto_download, links, backup,
         skip_silence]


def annotate(kind, title, text):
    """Shows [text] on the run's page. GitHub cuts long notes short, so it goes out in pieces."""
    lines, piece = text.replace("\r", "").split("\n"), ""
    for line in lines + [None]:
        if line is None or len(piece) + len(line) > 3_000:
            print("::%s title=%s::%s" % (kind, title, piece.replace("%", "%25").replace("\n", "%0A")))
            piece = ""
        piece += (line or "")[:2_900] + "\n"


def main():
    os.makedirs(SHOTS, exist_ok=True)
    serve()
    try:
        short_start() if sys.argv[3:] else walk()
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
