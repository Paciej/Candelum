#!/usr/bin/env python3
"""Candelum Manager: pairing and per-device MQTT accounts via Mosquitto Dynamic Security."""
import base64
import hashlib
import hmac
import json
import logging
import os
import re
import secrets
import socket
import ssl
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import paho.mqtt.client as mqtt
from zeroconf import ServiceInfo, Zeroconf

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
log = logging.getLogger("manager")

MQTT_HOST = os.environ.get("MQTT_HOST", "localhost")
MQTT_PORT = int(os.environ.get("MQTT_PORT", "1883"))
PUBLIC_MQTT_PORT = int(os.environ.get("PUBLIC_MQTT_PORT", "8883"))   # given to phones (TLS)
LIGHT_MQTT_PORT = int(os.environ.get("LIGHT_MQTT_PORT", "1883"))     # given to lights (plain until firmware supports TLS)
MANAGER_USER = os.environ["MANAGER_USER"]
MANAGER_PASS = os.environ["MANAGER_PASS"]
API_PORT = int(os.environ.get("API_PORT", "8443"))
STATE_FILE = Path(os.environ.get("STATE_DIRECTORY", ".")) / "state.json"
TLS_CERT = os.environ["TLS_CERT"]
TLS_KEY = os.environ.get("TLS_KEY") or os.path.join(os.environ.get("CREDENTIALS_DIRECTORY", ""), "server.key")
CA_FILE = os.environ["CA_FILE"]

CODE_TTL = 300          # a new pairing code every 5 minutes
MAX_FAILS = 5
LOCK_SECONDS = 60
ID_RE = re.compile(r"^[0-9A-Za-z]{6,32}$")  # no '/', '+', '#': the id lands in ACL topics
APP_RE = re.compile(r"^app-[0-9a-f]{8}$")

CA_PEM = ""
dynsec = None
store = None
pairing = None


class DynsecError(Exception):
    pass


class Dynsec:
    TOPIC = "$CONTROL/dynamic-security/v1"

    def __init__(self):
        self._pending = {}
        self._lock = threading.Lock()
        self.client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id="candelum-manager")
        self.client.username_pw_set(MANAGER_USER, MANAGER_PASS)
        self.client.reconnect_delay_set(1, 30)
        self.client.on_connect = self._on_connect
        self.client.on_message = self._on_message
        self.client.connect_async(MQTT_HOST, MQTT_PORT, keepalive=30)
        self.client.loop_start()

    def _on_connect(self, client, userdata, flags, reason, props):
        if reason.is_failure:
            log.error("Broker refused manager login: %s", reason)
            return
        client.subscribe(self.TOPIC + "/response", qos=1)
        log.info("Connected to broker as %s", MANAGER_USER)

    def _on_message(self, client, userdata, msg):
        try:
            responses = json.loads(msg.payload).get("responses", [])
        except ValueError:
            return
        if not responses:
            return
        cid = responses[0].get("correlationData")
        with self._lock:
            slot = self._pending.pop(cid, None)
        if slot:
            slot["responses"] = responses
            slot["event"].set()

    def run(self, commands, timeout=8):
        if not self.client.is_connected():
            raise DynsecError("manager is not connected to the broker")
        cid = uuid.uuid4().hex
        for c in commands:
            c["correlationData"] = cid
        slot = {"event": threading.Event(), "responses": []}
        with self._lock:
            self._pending[cid] = slot
        self.client.publish(self.TOPIC, json.dumps({"commands": commands}), qos=1)
        if not slot["event"].wait(timeout):
            with self._lock:
                self._pending.pop(cid, None)
            raise DynsecError("no response from dynamic security (timeout)")
        errors = [r for r in slot["responses"]
                  if r.get("error") and not str(r.get("command", "")).startswith("delete")]
        if errors:
            raise DynsecError("; ".join(f"{e.get('command')}: {e['error']}" for e in errors))
        return slot["responses"]


class Store:
    def __init__(self, path):
        self.path = path
        self.lock = threading.Lock()
        self.data = {"apps": {}, "devices": {}}
        if path.exists():
            self.data.update(json.loads(path.read_text()))

    def _save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(".tmp")
        tmp.write_text(json.dumps(self.data))
        os.chmod(tmp, 0o600)
        tmp.replace(self.path)

    @staticmethod
    def _hash(password, salt):
        return hashlib.scrypt(password.encode(), salt=salt, n=2**14, r=8, p=1, dklen=32)

    def add_app(self, username, password, name):
        salt = secrets.token_bytes(16)
        with self.lock:
            self.data["apps"][username] = {
                "salt": salt.hex(), "hash": self._hash(password, salt).hex(),
                "name": name, "created": int(time.time()),
            }
            self._save()

    def remove_app(self, username):
        with self.lock:
            self.data["apps"].pop(username, None)
            self._save()

    def verify(self, username, password):
        entry = self.data["apps"].get(username)
        if not entry:
            return False
        digest = self._hash(password, bytes.fromhex(entry["salt"]))
        return hmac.compare_digest(digest.hex(), entry["hash"])

    def add_device(self, dev_id):
        with self.lock:
            self.data.setdefault("devices", {})[dev_id] = {"created": int(time.time())}
            self._save()

    def remove_device(self, dev_id):
        with self.lock:
            self.data.setdefault("devices", {}).pop(dev_id, None)
            self._save()

    def list_devices(self):
        return [{"id": k, "created": v["created"]} for k, v in self.data.get("devices", {}).items()]

    def list_apps(self, current):
        return [{"username": k, "name": v["name"], "created": v["created"], "self": k == current}
                for k, v in self.data["apps"].items()]


class Pairing:
    def __init__(self):
        self.lock = threading.Lock()
        self.fails = 0
        self.locked_until = 0.0
        self.code = ""
        self.expires = 0.0
        self.renew("startup")

    def renew(self, reason):
        self.code = f"{secrets.randbelow(10**8):08d}"
        self.expires = time.time() + CODE_TTL
        log.info("PAIRING CODE: %s-%s  (valid %d min, reason: %s)",
                 self.code[:4], self.code[4:], CODE_TTL // 60, reason)

    def tick(self):
        with self.lock:
            if time.time() > self.expires:
                self.renew("expired")

    def check(self, supplied):
        """Returns True/False; raises PermissionError('locked') during lockout."""
        digits = re.sub(r"\D", "", supplied or "")
        with self.lock:
            now = time.time()
            if now < self.locked_until:
                raise PermissionError("locked")
            if now <= self.expires and hmac.compare_digest(digits, self.code):
                self.fails = 0
                self.renew("used")
                return True
            self.fails += 1
            if self.fails >= MAX_FAILS:
                self.locked_until = now + LOCK_SECONDS
                self.fails = 0
                self.renew("too many failed attempts")
            return False


def provision_app(name):
    username = "app-" + secrets.token_hex(4)
    password = secrets.token_urlsafe(18)
    dynsec.run([{"command": "createClient", "username": username, "password": password,
                 "roles": [{"rolename": "app"}]}])
    store.add_app(username, password, name)
    log.info("Paired app %s (%s)", username, name)
    return username, password


def provision_device(dev_id):
    role = f"light-{dev_id}"
    password = secrets.token_urlsafe(18)
    base = f"candelum/{dev_id}"
    acls = [
        ("subscribePattern", "candelum/#"),
        ("unsubscribePattern", "candelum/#"),
        ("publishClientReceive", f"{base}/cmd/#"),
        ("publishClientReceive", f"{base}/config/#"),
        ("publishClientReceive", "candelum/group/#"),
        ("publishClientSend", f"{base}/status/#"),
        ("publishClientSend", f"{base}/info"),
    ]
    cmds = [
        {"command": "deleteClient", "username": dev_id},
        {"command": "deleteRole", "rolename": role},
        {"command": "createRole", "rolename": role},
    ]
    cmds += [{"command": "addRoleACL", "rolename": role, "acltype": a, "topic": t, "allow": True}
             for a, t in acls]
    cmds.append({"command": "createClient", "username": dev_id, "password": password,
                 "clientid": dev_id, "roles": [{"rolename": role}]})
    dynsec.run(cmds)
    store.add_device(dev_id)
    log.info("Issued account for light %s", dev_id)
    return password


def clear_retained(dev_id):
    """Publishes empty retained messages on every retained topic of a removed light."""
    time.sleep(1.0)  # let the broker finish publishing the last will
    flt = f"candelum/{dev_id}/#"
    topics = set()

    def collect(client, userdata, msg):
        if msg.retain and msg.payload:
            topics.add(msg.topic)

    c = dynsec.client
    c.message_callback_add(flt, collect)
    c.subscribe(flt, qos=1)
    time.sleep(2.0)
    c.unsubscribe(flt)
    c.message_callback_remove(flt)
    for t in sorted(topics):
        c.publish(t, b"", qos=1, retain=True)
    log.info("Cleared %d retained topics of %s", len(topics), dev_id)


def remove_device(dev_id):
    dynsec.run([{"command": "deleteClient", "username": dev_id},
                {"command": "deleteRole", "rolename": f"light-{dev_id}"}])
    store.remove_device(dev_id)
    threading.Thread(target=clear_retained, args=(dev_id,), daemon=True).start()
    log.info("Removed light %s", dev_id)


class Handler(BaseHTTPRequestHandler):
    server_version = "CandelumManager/1"
    timeout = 10

    def log_message(self, fmt, *args):
        log.info("%s %s", self.address_string(), fmt % args)

    def _send(self, status, obj):
        body = json.dumps(obj).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n > 4096:
            raise ValueError("body too large")
        return json.loads(self.rfile.read(n) or b"{}")

    def _auth(self):
        header = self.headers.get("Authorization", "")
        if not header.startswith("Basic "):
            return None
        try:
            user, _, pw = base64.b64decode(header[6:]).decode().partition(":")
        except Exception:
            return None
        return user if store.verify(user, pw) else None

    def _route(self, method):
        path = self.path.split("?")[0].rstrip("/")
        host = self.connection.getsockname()[0]

        if method == "GET" and path == "/v1/info":
            return self._send(200, {"name": "Candelum Hub", "api": 1})

        if method == "GET" and path == "/v1/ca":
            return self._send(200, {"ca": CA_PEM})

        if method == "POST" and path == "/v1/pair":
            body = self._body()
            try:
                ok = pairing.check(str(body.get("code", "")))
            except PermissionError:
                return self._send(429, {"error": "too many attempts, try later"})
            if not ok:
                return self._send(403, {"error": "invalid or expired code"})
            username, password = provision_app(str(body.get("name", "phone"))[:40])
            return self._send(200, {"host": host, "port": PUBLIC_MQTT_PORT,
                                    "username": username, "password": password})

        user = self._auth()
        if user is None:
            return self._send(401, {"error": "unauthorized"})

        if method == "GET" and path == "/v1/devices":
            return self._send(200, {"devices": store.list_devices()})

        if method == "GET" and path == "/v1/apps":
            return self._send(200, {"apps": store.list_apps(user)})

        if method == "POST" and path == "/v1/devices":
            dev_id = str(self._body().get("id", ""))
            if not ID_RE.match(dev_id):
                return self._send(400, {"error": "invalid device id"})
            password = provision_device(dev_id)
            return self._send(200, {"host": host, "port": LIGHT_MQTT_PORT,
                                    "username": dev_id, "password": password})

        if method == "DELETE" and path.startswith("/v1/devices/"):
            dev_id = path.rsplit("/", 1)[1]
            if not ID_RE.match(dev_id):
                return self._send(400, {"error": "invalid device id"})
            remove_device(dev_id)
            return self._send(200, {"ok": True})

        if method == "DELETE" and path == "/v1/apps/me":
            dynsec.run([{"command": "deleteClient", "username": user}])
            store.remove_app(user)
            return self._send(200, {"ok": True})

        if method == "DELETE" and path.startswith("/v1/apps/"):
            target = path.rsplit("/", 1)[1]
            if not APP_RE.match(target):
                return self._send(400, {"error": "invalid app"})
            if target not in store.data["apps"]:
                return self._send(404, {"error": "unknown app"})
            dynsec.run([{"command": "deleteClient", "username": target}])
            store.remove_app(target)
            log.info("Revoked app %s", target)
            return self._send(200, {"ok": True})

        return self._send(404, {"error": "not found"})

    def _handle(self, method):
        try:
            self._route(method)
        except (ValueError, json.JSONDecodeError):
            self._send(400, {"error": "bad request"})
        except DynsecError as e:
            log.error("Dynsec: %s", e)
            self._send(502, {"error": "broker error"})
        except Exception:
            log.exception("Unhandled error")
            self._send(500, {"error": "internal error"})

    def do_GET(self): self._handle("GET")
    def do_POST(self): self._handle("POST")
    def do_DELETE(self): self._handle("DELETE")


def local_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        return s.getsockname()[0]
    finally:
        s.close()


def main():
    global dynsec, store, pairing, CA_PEM
    CA_PEM = Path(CA_FILE).read_text()
    digest = hashlib.sha256(ssl.PEM_cert_to_DER_cert(CA_PEM)).hexdigest().upper()
    log.info("CA fingerprint (SHA-256): %s", ":".join(digest[i:i + 2] for i in range(0, len(digest), 2)))

    store = Store(STATE_FILE)
    pairing = Pairing()
    dynsec = Dynsec()

    def ticker():
        while True:
            time.sleep(5)
            pairing.tick()
    threading.Thread(target=ticker, daemon=True).start()

    ip = local_ip()
    zc = Zeroconf()
    info = ServiceInfo(
        "_candelum._tcp.local.", "Candelum Hub._candelum._tcp.local.",
        addresses=[socket.inet_aton(ip)], port=API_PORT,
        properties={"v": "1", "mqtt": str(PUBLIC_MQTT_PORT), "tls": "1"},
        server=f"{socket.gethostname()}.local.")
    zc.register_service(info)
    log.info("mDNS: _candelum._tcp on %s:%d", ip, API_PORT)

    httpd = ThreadingHTTPServer(("0.0.0.0", API_PORT), Handler)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(TLS_CERT, TLS_KEY)
    httpd.socket = ctx.wrap_socket(httpd.socket, server_side=True, do_handshake_on_connect=False)
    try:
        httpd.serve_forever()
    finally:
        zc.unregister_service(info)
        zc.close()


if __name__ == "__main__":
    main()
