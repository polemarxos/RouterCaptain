"""python3 -m unittest server/test_watch.py"""
import base64
import http.server
import importlib.util
import io
import json
import os
import pty
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "routercaptain-watch.py")
spec = importlib.util.spec_from_file_location("rcw", SCRIPT)
rcw = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rcw)


def settings(**more):
    return rcw.Settings({"RCW_ADDRESS": "abc.myfritz.net:49317", "RCW_TOPIC": "t1", "RCW_LANG": "el", **more})


class Logic(unittest.TestCase):
    def setUp(self):
        self.sent = []
        self.online = True

    def sender(self, s, title, text):
        if self.online:
            self.sent.append((title, text))
        return self.online

    def test_address(self):
        for t in ("abc.myfritz.net:49317", " https://ABC.myfritz.net:49317/# "):
            self.assertEqual(rcw.parse_address(t), ("abc.myfritz.net", 49317))
        self.assertEqual(rcw.parse_address("home.example.org"), ("home.example.org", 443))
        for t in ("", "abc", "a b.net", "x.net:0", "x.net:70000", "a..b", "x.net;reboot", "$(id).net"):
            self.assertIsNone(rcw.parse_address(t), t)

    def test_three_failures_then_back(self):
        w = rcw.Watch(settings())
        self.assertEqual(w.check(True, True, 0), 60)
        self.assertEqual(w.check(False, True, 60), 20)
        w.check(False, True, 80); w.send(80, self.sender)
        self.assertEqual(self.sent, [])
        w.check(False, True, 100); w.send(100, self.sender)
        self.assertEqual(self.sent, [("Έπεσε το internet στο σπίτι", "Το router δεν απαντά εδώ και 40 δευτερόλεπτα. Μπορεί να φταίει η γραμμή, το ρεύμα ή το router.")])
        for t in range(120, 780, 20):
            w.check(False, True, t); w.send(t, self.sender)
        self.assertEqual(len(self.sent), 1)
        w.check(True, True, 780); w.send(780, self.sender); self.assertEqual(len(self.sent), 1)  # one good answer is not enough
        w.check(True, True, 800); w.send(800, self.sender)
        self.assertEqual(self.sent[1], ("Επανήλθε το internet στο σπίτι", "Έλειψε περίπου 12 λεπτά."))

    def test_short_hiccup_and_own_fault_say_nothing(self):
        w = rcw.Watch(settings())
        for ok in (False, False, True, False, False, True):
            w.check(ok, True, 0)
        for _ in range(10):
            w.check(False, False, 0)  # this server is offline itself
        w.check(False, True, 0); w.check(False, True, 0)
        self.assertEqual((w.waiting, w.down), ([], False))

    def test_unsent_messages_wait_and_melt_together(self):
        w = rcw.Watch(settings(RCW_LANG="en"))
        self.online = False
        for t in (0, 20, 40):
            w.check(False, True, t)
        w.send(40, self.sender)
        w = rcw.Watch(settings(RCW_LANG="en"), json.loads(json.dumps(w.state())))  # restarted meanwhile
        w.check(True, True, 7000); w.check(True, True, 7500)
        self.online = True
        w.send(7500, self.sender)
        self.assertEqual(self.sent, [("Internet at home is back", "It was gone for about 2 hours 5 minutes.")])
        self.assertEqual(w.waiting, [])

    def test_lengths(self):
        s = settings()
        self.assertEqual([s.length(x) for x in (59, 60, 119, 120, 3700, 7300)], ["59 δευτερόλεπτα", "1 λεπτό", "1 λεπτό", "2 λεπτά", "1 ώρα και 1 λεπτά", "2 ώρες και 1 λεπτά"])

    def test_all_languages_have_all_texts(self):
        for l in rcw.TEXTS.values():
            self.assertEqual(l.keys(), rcw.TEXTS["en"].keys())

    def test_wrong_settings(self):
        for bad in ({"RCW_ADDRESS": ""}, {"RCW_TOPIC": "a b"}):
            with self.assertRaises(ValueError):
                settings(**bad)


def make_key(folder):
    pem = subprocess.run(["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, check=True).stdout.decode()
    path = os.path.join(folder, "firebase")
    key = {"type": "service_account", "project_id": "my-home-1", "client_email": "x@my-home-1.iam.gserviceaccount.com", "private_key": pem}
    with open(path, "w") as f:
        json.dump(key, f)
    return key


class Key(unittest.TestCase):
    def test_signature_is_good_and_key_is_checked(self):
        with tempfile.TemporaryDirectory() as d:
            key = make_key(d)
            sig = rcw.sign(key["private_key"], b"hello")
            for name, data in (("pub", None), ("sig", sig), ("data", b"hello")):
                if data is None:
                    data = subprocess.run(["openssl", "pkey", "-in", "/dev/stdin", "-pubout"], input=key["private_key"].encode(), stdout=subprocess.PIPE, check=True).stdout
                with open(os.path.join(d, name), "wb") as f:
                    f.write(data)
            subprocess.run(["openssl", "dgst", "-sha256", "-verify", d + "/pub", "-signature", d + "/sig", d + "/data"], check=True, stdout=subprocess.DEVNULL)
            self.assertEqual(rcw.parse_key(json.dumps(key))["project_id"], "my-home-1")
            for bad in ("", "[]", "{}", '{"project_info": {}}', json.dumps({**key, "type": "user"}), json.dumps({**key, "project_id": "a/../b"})):
                with self.assertRaises(ValueError):
                    rcw.parse_key(bad)


class Update(unittest.TestCase):
    def test_only_a_whole_newer_program_counts(self):
        with open(rcw.__file__, encoding="utf-8") as f:
            text = f.read()
        self.assertIsNone(rcw.newer(text))
        next_one = text.replace('VERSION = "%s"' % rcw.VERSION, 'VERSION = "1.10.0"')
        self.assertEqual(rcw.newer(next_one), "1.10.0")
        self.assertIsNone(rcw.newer(next_one, "2.0"))
        for bad in ("", "<html>404</html>", next_one[:-200]):
            with self.assertRaises(ValueError):
                rcw.newer(bad)
        with self.assertRaises(SyntaxError):
            rcw.newer(next_one.replace("def newer(", "def newer("[:-1] + "[", 1))


class FindKey(unittest.TestCase):
    def test_from_the_input(self):
        with tempfile.TemporaryDirectory() as d:
            text = json.dumps(make_key(d))
        old = sys.stdin
        try:
            for given in (text, base64.b64encode(text.encode()).decode() + "\n"):
                sys.stdin = io.StringIO(given)
                self.assertEqual(rcw.read_key("-")["project_id"], "my-home-1")
            for bad in ("", "?!", "aGVsbG8="):
                sys.stdin = io.StringIO(bad)
                with self.assertRaises(SystemExit):
                    rcw.read_key("-")
        finally:
            sys.stdin = old

    def test_only_the_one_that_fits(self):
        with tempfile.TemporaryDirectory() as d:
            self.assertIsNone(rcw.find_key("my-home-1", d))
            make_key(d)
            os.rename(d + "/firebase", d + "/a.json")
            with open(d + "/google-services.json", "w") as f:
                f.write('{"project_info": {}}')
            self.assertEqual(rcw.find_key("my-home-1", d), d + "/a.json")
            self.assertIsNone(rcw.find_key("other", d))
            shutil.copyfile(d + "/a.json", d + "/b.json")
            self.assertIsNone(rcw.find_key("my-home-1", d))


class Terminal(unittest.TestCase):
    def test_asks_on_a_real_terminal(self):
        pid, fd = pty.fork()
        if pid == 0:
            os._exit(0 if rcw.ask("Where") == "key.json" else 1)
        os.read(fd, 100)
        os.write(fd, b"key.json\n")
        self.assertEqual(os.waitpid(pid, 0)[1], 0)
        os.close(fd)


class ForReal(unittest.TestCase):
    """The whole program against a router that goes away and a notification server."""

    def test_program(self):
        got = []

        class Google(http.server.BaseHTTPRequestHandler):
            logins = 0

            def do_POST(self):
                raw = self.rfile.read(int(self.headers["Content-Length"]))
                code, answer = 200, {}
                if self.path == "/token":
                    Google.logins += 1
                    jwt = urllib.parse.parse_qs(raw.decode())["assertion"][0].split(".")
                    claims = json.loads(base64.urlsafe_b64decode(jwt[1] + "=="))
                    assert claims["aud"] == "https://oauth2.googleapis.com/token" and claims["scope"].endswith("firebase.messaging") and len(jwt) == 3
                    answer = {"access_token": "T%d" % Google.logins, "expires_in": 3600}
                elif self.headers["Authorization"] != "Bearer T2":  # the first token is refused once
                    code, answer = 401, {"error": {"status": "UNAUTHENTICATED"}}
                else:
                    assert self.path == "/v1/my-home-1"
                    got.append(json.loads(raw)["message"])
                self.send_response(code); self.end_headers(); self.wfile.write(json.dumps(answer).encode())

            def log_message(self, *a):
                pass

        google = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Google)
        threading.Thread(target=google.serve_forever, daemon=True).start()
        base = "http://127.0.0.1:%d" % google.server_port

        def router(port=0):
            s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            s.bind(("127.0.0.1", port)); s.listen(20)
            return s

        home = router()
        port = home.getsockname()[1]
        with tempfile.TemporaryDirectory() as d:
            make_key(d)
            env = {"PATH": os.environ["PATH"], "RCW_ADDRESS": "127.0.0.1:%d" % port, "RCW_TOPIC": "t1", "CREDENTIALS_DIRECTORY": d, "RCW_TOKEN_URL": base + "/token", "RCW_SEND_URL": base + "/v1/%s",
                   "RCW_EVERY": "1", "RCW_AGAIN": "1", "RCW_LANG": "el", "STATE_DIRECTORY": d, "RCW_REFERENCE": "127.0.0.1:%d" % google.server_port}
            p = subprocess.Popen([sys.executable, SCRIPT, "run"], env=env, stdout=subprocess.PIPE, text=True)

            def until(n):
                end = time.time() + 20
                while len(got) < n and time.time() < end:
                    time.sleep(0.1)

            try:
                time.sleep(2); self.assertEqual(got, [])
                home.close(); until(1)
                self.assertEqual(got[0]["notification"]["title"], "Έπεσε το internet στο σπίτι"); self.assertEqual((got[0]["topic"], got[0]["android"]["priority"]), ("t1", "HIGH"))
                home = router(port); until(2)
                self.assertEqual(got[1]["notification"]["title"], "Επανήλθε το internet στο σπίτι")
            finally:
                p.terminate(); out = p.communicate(timeout=10)[0]; home.close(); google.shutdown(); google.server_close()
            self.assertEqual(p.returncode, 0)
            self.assertNotIn(str(port), out)  # the address stays out of the log


if __name__ == "__main__":
    unittest.main()
