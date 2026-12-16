#!/usr/bin/env python3
"""Local-only live web dashboard bridge for Lyriq Sense MQTT messages."""
import json
import os
import queue
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import paho.mqtt.client as mqtt

HOST = os.environ["SENSE_MQTT_HOST"]
PORT = int(os.environ.get("SENSE_MQTT_PORT", "8883"))
TOPIC = os.environ.get("SENSE_MQTT_TOPIC", "lyriq/sense").rstrip("/")
WEB_HOST = os.environ.get("SENSE_WEB_HOST", "127.0.0.1")
WEB_PORT = int(os.environ.get("SENSE_WEB_PORT", "8080"))
HTML = (Path(__file__).parent / "dashboard.html").read_bytes()
latest = {}
subscribers = set()
lock = threading.Lock()
broker_status = "conectando"

def on_connect(client, userdata, flags, reason_code, properties):
    global broker_status
    broker_status = "conectado" if not reason_code.is_failure else f"erro: {reason_code}"
    if not reason_code.is_failure:
        client.subscribe(f"{TOPIC}/+", qos=1)

def on_disconnect(client, userdata, disconnect_flags, reason_code, properties):
    global broker_status
    broker_status = "desconectado"

def on_message(client, userdata, message):
    if len(message.payload) > 70000:
        return
    try:
        data = json.loads(message.payload)
        if not isinstance(data, dict) or data.get("schema") != 1:
            return
        source = data.get("source")
        if source not in {"sensor", "orientation", "gps", "gnss", "gnss_raw", "nmea", "camera",
                          "camera_event", "camera_frame", "connectivity", "ble_scan", "wifi_scan", "device", "audio", "nfc"}:
            return
        entry = {"topic": message.topic, "message": data}
        encoded = json.dumps(entry, ensure_ascii=False, separators=(",", ":"))
        key = f"{source}:{data.get('name', '')}"
        with lock:
            latest[key] = entry
            if len(latest) > 300:
                latest.pop(next(iter(latest)))
            for receiver in tuple(subscribers):
                try:
                    if source == "camera_frame" and receiver.qsize() > 8:
                        continue
                    receiver.put_nowait(encoded)
                except queue.Full:
                    pass
    except (UnicodeDecodeError, ValueError, TypeError):
        return

class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def do_GET(self):
        if self.path == "/":
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(HTML)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(HTML)
        elif self.path == "/events":
            receiver = queue.Queue(maxsize=256)
            with lock:
                snapshot = list(latest.values())
                subscribers.add(receiver)
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Connection", "keep-alive")
            self.end_headers()
            try:
                self.wfile.write(f"event: status\ndata: {json.dumps(broker_status)}\n\n".encode())
                for entry in snapshot:
                    self.wfile.write(("data: " + json.dumps(entry, ensure_ascii=False) + "\n\n").encode())
                self.wfile.flush()
                while True:
                    try:
                        event = receiver.get(timeout=15)
                        self.wfile.write(("data: " + event + "\n\n").encode())
                    except queue.Empty:
                        self.wfile.write(b": heartbeat\n\n")
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError, OSError):
                pass
            finally:
                with lock:
                    subscribers.discard(receiver)
        else:
            self.send_error(404)

client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, protocol=mqtt.MQTTv5)
client.on_connect = on_connect
client.on_disconnect = on_disconnect
client.on_message = on_message
user = os.environ.get("SENSE_MQTT_USER")
if user:
    client.username_pw_set(user, os.environ.get("SENSE_MQTT_PASSWORD", ""))
client.tls_set()
client.connect(HOST, PORT, keepalive=60)
client.loop_start()
print(f"Dashboard at http://{WEB_HOST}:{WEB_PORT} (local binding)", flush=True)
try:
    ThreadingHTTPServer((WEB_HOST, WEB_PORT), Handler).serve_forever()
finally:
    client.loop_stop()
    client.disconnect()
