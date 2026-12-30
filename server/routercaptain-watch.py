#!/usr/bin/env python3
"""RouterCaptain Watch: tells your phone when the internet at home is down.

Runs on any Linux server outside your home (Python 3.8+, systemd 247+, openssl; nothing else to install).
The message goes through your own Firebase project, see README.md.
It only opens a connection to your router's internet address and closes it again. It never signs in.

  sudo python3 routercaptain-watch.py install     asks what it needs, starts by itself after every reboot
  sudo routercaptain-watch status                 what it sees now
  sudo routercaptain-watch test                   sends a test notification
  sudo routercaptain-watch update                 gets the newest version from GitHub, keeps the settings
  sudo routercaptain-watch remove                 removes everything
"""
import argparse
import base64
import json
import os
import re
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

VERSION = "1.3.0"
SOURCE = "https://raw.githubusercontent.com/polemarxos/RouterCaptain/main/server/routercaptain-watch.py"
NAME = "routercaptain-watch"
PROGRAM = "/usr/local/bin/" + NAME
CONFIG = "/etc/" + NAME + ".conf"
KEY = "/etc/" + NAME + "-firebase.json"
UNIT = "/etc/systemd/system/" + NAME + ".service"
STATE_DIR = "/var/lib/" + NAME

TEXTS = {
    "en": {
        "down": "Internet at home is down",
        "down_text": "The router has not answered for {time}. It may be the line, the power or the router.",
        "up": "Internet at home is back",
        "up_text": "It was gone for about {time}.",
        "test": "RouterCaptain Watch works",
        "test_text": "You will get a message like this when the internet at home is down.",
        "s": "{} seconds", "m": "{} minutes", "m1": "1 minute", "h": "{} hours {} minutes", "h1": "1 hour {} minutes",
    },
    "el": {
        "down": "Έπεσε το internet στο σπίτι",
        "down_text": "Το router δεν απαντά εδώ και {time}. Μπορεί να φταίει η γραμμή, το ρεύμα ή το router.",
        "up": "Επανήλθε το internet στο σπίτι",
        "up_text": "Έλειψε περίπου {time}.",
        "test": "Το RouterCaptain Watch δουλεύει",
        "test_text": "Τέτοιο μήνυμα θα έρχεται όταν πέφτει το internet στο σπίτι.",
        "s": "{} δευτερόλεπτα", "m": "{} λεπτά", "m1": "1 λεπτό", "h": "{} ώρες και {} λεπτά", "h1": "1 ώρα και {} λεπτά",
    },
}

# Reached only to find out whether this server itself is online.
REFERENCES = [("1.1.1.1", 443), ("8.8.8.8", 443), ("9.9.9.9", 443)]


def say(text):
    print(text, flush=True)


def parse_address(text):
    """'https://abc.myfritz.net:49317/#' -> ('abc.myfritz.net', 49317), or None."""
    t = re.sub(r"^https?://", "", text.strip().lower())
    t = re.split(r"[/#?]", t)[0]
    m = re.match(r"^([a-z0-9]([a-z0-9.-]*[a-z0-9])?)(?::(\d{1,5}))?$", t)
    if not m or "." not in m.group(1) or ".." in m.group(1):
        return None
    port = int(m.group(3) or 443)
    return (m.group(1), port) if 1 <= port <= 65535 else None


def answers(host, port, timeout=8.0):
    """Does something accept a connection? Looks the name up again every time, because the address changes."""
    try:
        with socket.create_connection((host, port), timeout):
            return True
    except (OSError, UnicodeError):
        return False


def server_online(references=None):
    return any(answers(h, p, 5.0) for h, p in (references or REFERENCES))


class Settings:
    def __init__(self, values):
        self.address = parse_address(values.get("RCW_ADDRESS", ""))
        self.topic = values.get("RCW_TOPIC", "")
        self.lang = values.get("RCW_LANG", "en")
        self.every = max(1, int(values.get("RCW_EVERY", "60")))
        self.again = max(1, int(values.get("RCW_AGAIN", "20")))
        self.fails = max(1, int(values.get("RCW_FAILS", "3")))
        if self.address is None:
            raise ValueError("the address is missing or wrong")
        if not re.match(r"^[A-Za-z0-9_-]{1,64}$", self.topic):
            raise ValueError("the topic is missing or wrong")

    @staticmethod
    def read(path=CONFIG):
        values = {}
        with open(path, encoding="utf-8") as f:
            for line in f:
                k, eq, v = line.strip().partition("=")
                if eq and not k.startswith("#"):
                    values[k] = v
        return Settings(values)

    def text(self, key):
        return TEXTS.get(self.lang, TEXTS["en"])[key]

    def length(self, seconds):
        s = int(max(0, seconds))
        if s < 60:
            return self.text("s").format(s)
        if s < 3600:
            return self.text("m1" if s < 120 else "m").format(s // 60)
        if s < 7200:
            return self.text("h1").format(s % 3600 // 60)
        return self.text("h").format(s // 3600, s % 3600 // 60)


class KeyProblem(ValueError):
    pass


def parse_key(text):
    """Checks the private key file of a Firebase service account."""
    try:
        k = json.loads(text)
    except ValueError:
        raise KeyProblem("this is not a JSON file")
    if isinstance(k, dict) and "project_info" in k:
        raise KeyProblem("this is google-services.json, which belongs in the app. The server needs the private key from Service accounts")
    if not isinstance(k, dict) or k.get("type") != "service_account" or not all(k.get(n) for n in ("project_id", "client_email", "private_key")):
        raise KeyProblem("this is not the private key of a service account")
    if not re.match(r"^[a-z0-9-]{4,64}$", k["project_id"]):
        raise KeyProblem("the project name in the key is wrong")
    return k


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def sign(private_key, data):
    """RSA-SHA256 by openssl. The key goes through a pipe, never into a file or the process list."""
    r, w = os.pipe()
    try:
        os.write(w, private_key.encode())  # about 1.7 kB, a pipe takes 64
        os.close(w)
        w = -1
        return subprocess.run(["openssl", "dgst", "-sha256", "-sign", "/dev/fd/%d" % r], input=data, pass_fds=(r,),
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, check=True, timeout=20).stdout
    finally:
        os.close(r)
        if w >= 0:
            os.close(w)


class Firebase:
    TOKEN_URL = "https://oauth2.googleapis.com/token"
    SEND_URL = "https://fcm.googleapis.com/v1/projects/%s/messages:send"

    def __init__(self, key, token_url=None, send_url=None):
        self.key = key
        self.token_url = token_url or self.TOKEN_URL
        self.send_url = (send_url or self.SEND_URL) % key["project_id"]
        self.token = ""
        self.until = 0.0
        self.error = ""

    def _post(self, url, body, head):
        with urllib.request.urlopen(urllib.request.Request(url, body, head), timeout=15) as r:
            return json.loads(r.read() or b"{}")

    def _login(self, now):
        if self.token and now < self.until:
            return
        claims = {"iss": self.key["client_email"], "scope": "https://www.googleapis.com/auth/firebase.messaging",
                  "aud": self.TOKEN_URL, "iat": int(now), "exp": int(now) + 3600}
        head = b64(b'{"alg":"RS256","typ":"JWT"}') + "." + b64(json.dumps(claims).encode())
        jwt = head + "." + b64(sign(self.key["private_key"], head.encode()))
        body = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": jwt}).encode()
        got = self._post(self.token_url, body, {"Content-Type": "application/x-www-form-urlencoded"})
        self.token = got["access_token"]
        self.until = now + int(got.get("expires_in", 3600)) - 300

    def __call__(self, settings, title, message):
        """True when Google took the message."""
        body = json.dumps({"message": {
            "topic": settings.topic,
            "notification": {"title": title, "body": message},
            # One place on the phone: "is back" replaces "is down", also while the phone is offline.
            "android": {"priority": "HIGH", "ttl": "86400s", "collapse_key": "home",
                        "notification": {"channel_id": "outage", "tag": "home"}},
        }}).encode()
        self.error = ""
        for attempt in (1, 2):
            try:
                self._login(time.time())
                self._post(self.send_url, body, {"Content-Type": "application/json", "Authorization": "Bearer " + self.token})
                return True
            except urllib.error.HTTPError as e:
                try:
                    d = json.loads(e.read())["error"]
                    why = d if isinstance(d, str) else d.get("status", "")
                except (ValueError, KeyError, TypeError, OSError):
                    why = ""
                self.error = "Google answered %d %s" % (e.code, why)
                if e.code == 401 and attempt == 1:
                    self.token = ""
                    continue
                break
            except (OSError, ValueError, KeyError, subprocess.SubprocessError) as e:
                self.error = type(e).__name__
                break
        say("notification not sent, trying again later: " + self.error)
        return False


class Watch:
    """Decides, one check at a time, whether the home is down. No sleeping in here, so that it can be tested."""

    def __init__(self, settings, state=None):
        self.s = settings
        state = state or {}
        self.down = bool(state.get("down", False))
        self.since = float(state.get("since", 0))
        self.waiting = list(state.get("waiting", []))
        self.failed = 0
        self.first = 0.0
        self.good = 0

    def state(self):
        return {"down": self.down, "since": self.since, "waiting": self.waiting}

    def check(self, ok, online, now):
        """[ok] the home answered, [online] this server has internet itself. Returns the seconds until the next check."""
        if ok:
            self.failed = 0
            if not self.down:
                return self.s.every
            self.good += 1
            if self.good < 2:
                return self.s.again
            self.down = False
            self.waiting.append({"kind": "up", "seconds": now - self.since})
            say("home is back")
            return self.s.every
        self.good = 0
        if not online:
            # The fault is on this side, so nothing is known about the home.
            self.failed = 0
            return self.s.again
        if self.down:
            return self.s.again
        if self.failed == 0:
            self.first = now
        self.failed += 1
        if self.failed >= self.s.fails:
            self.down, self.since, self.good = True, self.first, 0
            self.waiting.append({"kind": "down"})
            say("home does not answer")
        return self.s.again

    def send(self, now, sender):
        """Sends what is waiting, oldest first. What cannot be sent stays for the next time."""
        # Down and up both unsent: one message about the whole outage is enough.
        while len(self.waiting) >= 2 and self.waiting[0]["kind"] == "down" and self.waiting[1]["kind"] == "up":
            self.waiting.pop(0)
        while self.waiting:
            w = self.waiting[0]
            t = self.s.text
            if w["kind"] == "down":
                ok = sender(self.s, t("down"), t("down_text").format(time=self.s.length(now - self.since)))
            else:
                ok = sender(self.s, t("up"), t("up_text").format(time=self.s.length(w["seconds"])))
            if not ok:
                return
            self.waiting.pop(0)


def load_state(folder):
    try:
        with open(os.path.join(folder, "state.json"), encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def save_state(folder, state):
    path = os.path.join(folder, "state.json")
    try:
        with open(path + ".new", "w", encoding="utf-8") as f:
            json.dump(state, f)
        os.replace(path + ".new", path)
    except OSError as e:
        say("state not saved: " + type(e).__name__)


def run(values):
    settings = Settings(values)
    folder = values.get("STATE_DIRECTORY", STATE_DIR).split(":")[0]
    references = None
    if values.get("RCW_REFERENCE"):  # for the tests
        h, p = values["RCW_REFERENCE"].rsplit(":", 1)
        references = [(h, int(p))]
    with open(os.path.join(values.get("CREDENTIALS_DIRECTORY", ""), "firebase"), encoding="utf-8") as f:
        sender = Firebase(parse_key(f.read()), values.get("RCW_TOKEN_URL"), values.get("RCW_SEND_URL"))  # the addresses only for the tests
    watch = Watch(settings, load_state(folder))
    stop = threading.Event()
    for s in (signal.SIGTERM, signal.SIGINT):
        signal.signal(s, lambda *_: stop.set())
    say("started, version " + VERSION)
    last = None
    while not stop.is_set():
        ok = answers(*settings.address)
        wait = watch.check(ok, ok or server_online(references), time.time())
        watch.send(time.time(), sender)
        now = watch.state()
        if now != last:
            save_state(folder, now)
            last = json.loads(json.dumps(now))
        stop.wait(wait)
    say("stopped")


UNIT_TEXT = """[Unit]
Description=RouterCaptain Watch: tells the phone when the internet at home is down
After=network-online.target
Wants=network-online.target

[Service]
ExecStart={python} {program} run
EnvironmentFile={config}
LoadCredential=firebase:{key}
DynamicUser=yes
StateDirectory={name}
Restart=always
RestartSec=10
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
PrivateDevices=yes
ProtectKernelTunables=yes
ProtectControlGroups=yes
RestrictAddressFamilies=AF_INET AF_INET6 AF_UNIX
CapabilityBoundingSet=
MemoryMax=64M

[Install]
WantedBy=multi-user.target
"""


def need_root():
    if os.geteuid() != 0:
        sys.exit("Please run this with sudo.")


def ask(question, default="", option="see --help"):
    try:
        # Two files, because Python cannot open a terminal for reading and writing at once.
        with open("/dev/tty", "w", encoding="utf-8") as out, open("/dev/tty", encoding="utf-8", errors="replace") as t:
            out.write(question + (" [" + default + "]" if default else "") + ": ")
            out.flush()
            return t.readline().strip() or default
    except OSError:
        pass
    # No terminal of its own, for example in a web console or a script.
    if sys.stdin is not None and sys.stdin.isatty():
        try:
            return input(question + (" [" + default + "]" if default else "") + ": ").strip() or default
        except (EOFError, OSError):
            pass
    sys.exit("Cannot ask here: " + question + ".\nAdd it to the end of the command: " + option)


def systemctl(*args, quiet=False):
    return subprocess.run(["systemctl", *args], stdout=subprocess.DEVNULL if quiet else None, stderr=subprocess.DEVNULL if quiet else None).returncode


def write_secret(path, text):
    """Only root can read these files; systemd hands them to the program."""
    if os.path.exists(path + ".new"):
        os.remove(path + ".new")
    fd = os.open(path + ".new", os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write(text)
    os.replace(path + ".new", path)


def find_key(project, folder="."):
    """The key file in this folder, if there is exactly one that fits."""
    fits = []
    for name in sorted(os.listdir(folder)):
        path = os.path.join(folder, name)
        if not name.endswith(".json") or not os.path.isfile(path) or os.path.getsize(path) > 20000:
            continue
        try:
            with open(path, encoding="utf-8") as f:
                key = parse_key(f.read())
        except (OSError, ValueError):
            continue
        if not project or key["project_id"] == project:
            fits.append(path)
    return fits[0] if len(fits) == 1 else None


def read_key(path, project=None):
    """From a file, from the last installation, or pasted into the terminal."""
    try:
        if path == "-":  # from the app's command: base64, so that no file and no process list shows it
            text = sys.stdin.read(40000).strip()
            return parse_key(text if text.startswith("{") else base64.b64decode(text, validate=True).decode("utf-8"))
        if path:
            with open(path, encoding="utf-8") as f:
                return parse_key(f.read())
        if os.path.exists(KEY):
            with open(KEY, encoding="utf-8") as f:
                stored = parse_key(f.read())
            if not project or stored["project_id"] == project:
                return stored
            say("The stored key belongs to another Firebase project (%s)." % stored["project_id"])
        found = find_key(project)
        if found:
            say("Using the key in " + found)
            return read_key(found)
        first = ask("Firebase private key: the path of the file, or paste its content here", option="--key key.json")
        if not first.startswith("{"):
            return read_key(os.path.expanduser(first))
        text = first
        with open("/dev/tty", encoding="utf-8", errors="replace") as t:
            while len(text) < 20000:
                try:
                    json.loads(text)
                    break
                except ValueError:
                    line = t.readline()
                    if not line:
                        break
                    text += line
        return parse_key(text)
    except (OSError, ValueError) as e:
        sys.exit("Firebase key: %s" % e)


def install(a):
    need_root()
    if not shutil.which("systemctl"):
        sys.exit("This needs a Linux with systemd (Ubuntu, Debian, Fedora ...).")
    if not shutil.which("openssl"):
        sys.exit("openssl is missing. On Ubuntu and Debian: sudo apt install openssl")
    version = subprocess.run(["systemctl", "--version"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL).stdout.decode(errors="replace")
    number = re.search(r"systemd (\d+)", version)
    if number and int(number.group(1)) < 247:
        sys.exit("systemd %s is too old, 247 or newer is needed (Ubuntu 22.04, Debian 11 or newer)." % number.group(1))
    old = {}
    if os.path.exists(CONFIG):
        try:
            o = Settings.read()
            old = {"address": "%s:%d" % o.address, "topic": o.topic, "lang": o.lang}
        except (OSError, ValueError):
            pass
    address = a.address or old.get("address") or ask("Internet address of your router, like abc.myfritz.net:49317", option="--address abc.myfritz.net:49317")
    if parse_address(address) is None:
        sys.exit("This is not an address like abc.myfritz.net:49317")
    lang = a.lang or old.get("lang") or ask("Language of the messages, en or el", "en", "--lang en")
    if lang not in TEXTS:
        sys.exit("Languages: " + ", ".join(TEXTS))
    topic = a.topic or old.get("topic") or "rc-" + secrets.token_hex(12)
    key = read_key(a.key, a.project)
    if a.project and key["project_id"] != a.project:
        sys.exit("The app uses the Firebase project '%s', but this key belongs to '%s'. Both must be the same." % (a.project, key["project_id"]))
    values = {
        "RCW_ADDRESS": "%s:%d" % parse_address(address), "RCW_TOPIC": topic, "RCW_LANG": lang}
    if re.search(r"[\s\"'\\]", "".join(values.values())):
        sys.exit("Spaces and quotes are not allowed in the settings.")
    settings = Settings(values)

    source = os.path.abspath(__file__)
    if source != PROGRAM:
        shutil.copyfile(source, PROGRAM + ".new")
        os.chmod(PROGRAM + ".new", 0o755)
        os.replace(PROGRAM + ".new", PROGRAM)
    write_secret(CONFIG, "".join("%s=%s\n" % kv for kv in values.items()))
    write_secret(KEY, json.dumps(key))
    with open(UNIT, "w", encoding="utf-8") as f:
        f.write(UNIT_TEXT.format(python=sys.executable or "/usr/bin/python3", program=PROGRAM, config=CONFIG, key=KEY, name=NAME))
    systemctl("daemon-reload")
    systemctl("enable", NAME, quiet=True)
    if systemctl("restart", NAME) != 0:
        sys.exit("It did not start. See: journalctl -u " + NAME)

    say("")
    say("Installed. It checks once a minute and starts by itself after a reboot.")
    if answers(*settings.address):
        say("OK   Your router answers from here.")
    else:
        say("!!   Your router does not answer from here. Check the address and that internet access over HTTPS is on.")
        say("     If your home has only IPv6, this server needs IPv6 too.")
    say("")
    if not a.topic and not old.get("topic"):
        say("!!   Without --topic the app does not know the channel. Copy the command in the app instead.")
    say("Now send yourself a test:  sudo " + NAME + " test")
    if a.key and a.key != "-" and os.path.abspath(a.key) != KEY:
        say("The key is stored now. You can delete the file you copied: " + a.key)


def status():
    need_root()
    try:
        s = Settings.read()
    except (OSError, ValueError) as e:
        sys.exit("Not installed, or the settings are wrong: %s" % e)
    say("Program:  " + ("running" if systemctl("is-active", NAME, quiet=True) == 0 else "NOT running, see: journalctl -u " + NAME))
    say("Router:   " + ("answers" if answers(*s.address) else "does not answer"))
    st = load_state(STATE_DIR)
    if st.get("down"):
        say("Down for: " + s.length(time.time() - st.get("since", time.time())))
    if st.get("waiting"):
        say("Messages waiting to be sent: %d" % len(st["waiting"]))


def test():
    need_root()
    try:
        s = Settings.read()
        with open(KEY, encoding="utf-8") as f:
            sender = Firebase(parse_key(f.read()))
    except (OSError, ValueError) as e:
        sys.exit("Not installed, or the settings are wrong: %s" % e)
    if sender(s, s.text("test"), s.text("test_text")):
        say("Google took the message. It should be on your phone in a few seconds.")
        say("If not: in the app, Settings, load google-services.json of the project '%s' and allow notifications." % sender.key["project_id"])
    else:
        sys.exit("Not sent. " + ("The Firebase Cloud Messaging API is off, or the key has no right to it." if "403" in sender.error else "See README.md, If something does not work."))


def newer(text, than=VERSION):
    """Version of this program text when it is whole and newer, else None."""
    m = re.search(r'^VERSION = "(\d+(?:\.\d+)+)"$', text, re.M)
    if not m or 'NAME = "%s"' % NAME not in text or not text.rstrip().endswith("main()"):
        raise ValueError("this is not the program")
    compile(text, NAME, "exec")
    number = lambda v: [int(x) for x in v.split(".")]
    return m.group(1) if number(m.group(1)) > number(than) else None


def update():
    need_root()
    if not os.path.exists(PROGRAM) or not os.path.exists(CONFIG):
        sys.exit("Not installed yet.")
    try:
        with urllib.request.urlopen(SOURCE, timeout=20) as r:
            text = r.read(1000000).decode("utf-8")
        version = newer(text)
    except (OSError, ValueError, SyntaxError) as e:
        sys.exit("No update: %s" % e)
    if not version:
        say("Already the newest version, " + VERSION)
        return
    shutil.copyfile(PROGRAM, PROGRAM + ".old")
    with open(PROGRAM + ".new", "w", encoding="utf-8") as f:
        f.write(text)
    os.chmod(PROGRAM + ".new", 0o755)
    os.replace(PROGRAM + ".new", PROGRAM)
    # The new version sets itself up with the stored settings and restarts the service.
    if subprocess.run([sys.executable, PROGRAM, "install"]).returncode != 0:
        os.chmod(PROGRAM + ".old", 0o755)
        os.replace(PROGRAM + ".old", PROGRAM)
        subprocess.run([sys.executable, PROGRAM, "install"], stdout=subprocess.DEVNULL)
        sys.exit("The new version did not start. The old one is back.")
    os.remove(PROGRAM + ".old")
    say("Updated from %s to %s." % (VERSION, version))


def remove():
    need_root()
    systemctl("disable", "--now", NAME, quiet=True)
    for p in (UNIT, CONFIG, KEY, PROGRAM):
        if os.path.exists(p):
            os.remove(p)
    for d in (STATE_DIR, "/var/lib/private/" + NAME):
        if os.path.islink(d):
            os.remove(d)
        else:
            shutil.rmtree(d, ignore_errors=True)
    systemctl("daemon-reload")
    say("Removed.")


def main():
    p = argparse.ArgumentParser(prog=NAME, description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--version", action="version", version=VERSION)
    c = p.add_subparsers(dest="command", required=True)
    i = c.add_parser("install", help="install or change the settings")
    i.add_argument("--address", help="abc.myfritz.net:49317")
    i.add_argument("--topic", help="name of the channel, from the app")
    i.add_argument("--project", help="Firebase project of the app, to check that the key fits")
    i.add_argument("--key", help="private key file of the Firebase service account, or - to read it from the input")
    i.add_argument("--lang", choices=sorted(TEXTS))
    for n in ("status", "test", "update", "remove", "run"):
        c.add_parser(n)
    a = p.parse_args()
    if a.command == "install":
        install(a)
    elif a.command == "run":
        run(dict(os.environ))
    else:
        {"status": status, "test": test, "update": update, "remove": remove}[a.command]()


if __name__ == "__main__":
    main()
