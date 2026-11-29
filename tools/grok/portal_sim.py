#!/usr/bin/env python3
"""Portal Grok simulé : parle le protocole Grok Gadgets 0.1.0 à une gateway.

Prototype de référence du futur client Kotlin (core/ de Muse_portal) :
hello -> poll (long-poll) -> commande -> ack(+state) ; events (bouton, réponse).
Transport : TCP loopback (défaut 127.0.0.1:8765) ou TLS avec CA épinglée (--ca).

  python3 portal_sim.py --device portal-salon --token-file dev.token
"""
import argparse, json, socket, ssl, sys, time, uuid, threading
from capabilities import CAPABILITIES, SCHEMAS

class Screen:
    """L'« écran » du Portal, réduit à un état JSON (max 32 clés)."""
    def __init__(self):
        self.state = {"button": {"pressed": False}, "screen": {"view": "home"},
                      "cards": [], "timers": [], "volume": 50, "lights": {}, "pending_question": None}

    def apply(self, cap, a):
        s = self.state
        if cap == "display.notify":     s["screen"] = {"view": "home", "banner": a["text"]}
        elif cap == "display.show_page": s["screen"] = {"view": "page", "title": a.get("title", "")}
        elif cap == "display.show_images": s["screen"] = {"view": "images", "count": len(a["urls"])}
        elif cap == "display.tiles":    s["screen"] = {"view": "tiles", "count": len(a["tiles"])}
        elif cap == "display.open_url":
            if not a["url"].startswith("https://"): raise ValueError("only https URLs")
            s["screen"] = {"view": "web", "url": a["url"]}
        elif cap == "display.close":    s["screen"] = {"view": "home"}
        elif cap == "display.ask":
            s["pending_question"] = a["question_id"]; s["screen"] = {"view": "ask", "question": a["question"]}
        elif cap == "home.set_cards":   s["cards"] = [c["title"] for c in a["cards"]]
        elif cap == "timer.set":        s["timers"].append({"name": a.get("name", "minuteur"), "seconds": a["seconds"]})
        elif cap == "timer.cancel":
            s["timers"] = [t for t in s["timers"] if a.get("name") not in (None, t["name"])] if a.get("name") else []
        elif cap == "audio.speak":      s["last_spoken"] = a["text"][:80]
        elif cap == "audio.volume":     s["volume"] = a["percent"]
        elif cap == "lights.set":
            s["lights"][a["room"]] = {"on": a["on"], **({"brightness": a["brightness"]} if "brightness" in a else {})}
        else: raise ValueError(f"unknown capability {cap}")
        print(f"[écran] {cap} {json.dumps(a, ensure_ascii=False)}", flush=True)

class Link:
    def __init__(self, host, port, ca=None, server_name=None):
        raw = socket.create_connection((host, port), timeout=15)
        if ca:
            ctx = ssl.create_default_context(cafile=ca)   # CA de la gateway épinglée
            raw = ctx.wrap_socket(raw, server_hostname=server_name or host)
        self.sock, self.buf = raw, b""
        self.lock = threading.Lock()

    def call(self, frame):
        with self.lock:
            data = json.dumps(frame, separators=(",", ":")).encode() + b"\n"
            self.sock.sendall(data)
            while b"\n" not in self.buf:
                chunk = self.sock.recv(4096)
                if not chunk: raise ConnectionError("gateway closed")
                self.buf += chunk
            line, self.buf = self.buf.split(b"\n", 1)
            return json.loads(line)

def run(args):
    token = open(args.token_file).read().strip()
    screen, boot = Screen(), "boot-" + uuid.uuid4().hex[:12]
    link = Link(args.host, args.port, args.ca, args.server_name)
    hello = {"type": "hello", "protocol_version": "0.1.0", "token": token, "device": {
        "device_id": args.device, "model": "Meta Portal 10 (simulated Grok Portal)",
        "firmware_version": "0.0.1-proto", "boot_id": boot, "simulated": True,
        "capabilities": CAPABILITIES, "capability_schemas": SCHEMAS, "state": screen.state}}
    r = link.call(hello)
    if not r.get("ok"): sys.exit(f"hello refusé: {r}")
    print(f"[portal] en ligne comme {args.device} ({len(json.dumps(hello))} octets de hello)", flush=True)
    seq, last_state, end = 0, time.time(), time.time() + args.duration if args.duration else None
    if args.press_button:   # simule un appui sur le bouton Grok de l'accueil
        seq += 1; print("[portal] event button", link.call({"type": "event", "event_id": f"{boot}-{seq}", "name": "button", "data": {"pressed": True}}), flush=True)
    while end is None or time.time() < end:
        r = link.call({"type": "poll", "wait_ms": 2500})
        if not r.get("ok"): print("[portal] poll:", r, flush=True); time.sleep(1); continue
        for cmd in r.get("commands") or []:
            try:
                screen.apply(cmd["capability"], cmd.get("arguments") or {})
                ack = {"type": "ack", "command_id": cmd["command_id"], "status": "executed", "state": screen.state}
            except Exception as e:
                ack = {"type": "ack", "command_id": cmd["command_id"], "status": "failed",
                       "error": {"code": "device_error", "message": str(e)[:200]}, "state": screen.state}
            print("[portal] ack", link.call(ack), flush=True)
            if cmd["capability"] == "display.ask" and args.auto_answer:
                seq += 1
                ev = {"type": "event", "event_id": f"{boot}-{seq}", "name": "ask.answer",
                      "data": {"question_id": cmd["arguments"]["question_id"], "approved": True}}
                print("[portal] event ask.answer", link.call(ev), flush=True)
        if time.time() - last_state > 3:
            link.call({"type": "state", "state": screen.state}); last_state = time.time()

if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--device", default="portal-salon")
    p.add_argument("--token-file", required=True)
    p.add_argument("--host", default="127.0.0.1"); p.add_argument("--port", type=int, default=8765)
    p.add_argument("--ca"); p.add_argument("--server-name")
    p.add_argument("--duration", type=float, default=0)
    p.add_argument("--auto-answer", action="store_true"); p.add_argument("--press-button", action="store_true")
    run(p.parse_args())
