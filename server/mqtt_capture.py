#!/usr/bin/env python3
"""Subscribe to Lyriq Sense MQTT telemetry and append validated JSON lines locally."""
import base64
import binascii
import json
import os
from pathlib import Path
from datetime import datetime, timezone
import paho.mqtt.client as mqtt

HOST = os.environ["SENSE_MQTT_HOST"]
PORT = int(os.environ.get("SENSE_MQTT_PORT", "8883"))
TOPIC = os.environ.get("SENSE_MQTT_TOPIC", "lyriq/sense")
OUTPUT = Path(os.environ.get("SENSE_OUTPUT_DIR", "./data")).resolve()
OUTPUT.mkdir(parents=True, exist_ok=True)

def on_connect(client, userdata, flags, reason_code, properties):
    if reason_code.is_failure:
        print(f"MQTT connection refused: {reason_code}", flush=True)
        return
    client.subscribe(f"{TOPIC}/+", qos=1)
    print(f"Subscribed to {TOPIC}/+", flush=True)

def on_message(client, userdata, message):
    if len(message.payload) > 70000:
        return
    try:
        data = json.loads(message.payload)
        if data.get("schema") != 1 or data.get("source") not in ("sensor", "gps", "gnss", "gnss_raw", "nmea", "camera", "camera_event", "camera_frame", "connectivity", "ble_scan", "wifi_scan", "device", "audio", "audio_error", "nfc"):
            return
        device_id = data.get("device_id", "")
        if not isinstance(device_id, str) or not all(c.isalnum() or c == "-" for c in device_id):
            return
        if data.get("source") == "camera_frame":
            encoded = data.get("jpeg_base64", "")
            if not isinstance(encoded, str) or len(encoded) > 65000:
                return
            frame = base64.b64decode(encoded, validate=True)
            if len(frame) > 48000 or not frame.startswith(bytes.fromhex("ffd8")) or not frame.endswith(bytes.fromhex("ffd9")):
                return
            day = datetime.now(timezone.utc).strftime("%Y-%m-%d")
            folder = OUTPUT / "camera" / day / device_id
            folder.mkdir(parents=True, exist_ok=True)
            timestamp = int(data.get("utc_ms", 0))
            if timestamp <= 0:
                return
            (folder / f"{timestamp}.jpg").write_bytes(frame)
            return
        if "values" in data and (not isinstance(data["values"], list) or len(data["values"]) > 32):
            return
        day = datetime.now(timezone.utc).strftime("%Y-%m-%d")
        path = OUTPUT / f"{day}-{device_id}.jsonl"
        record = {"topic": message.topic, **data}
        with path.open("a", encoding="utf-8") as file:
            file.write(json.dumps(record, ensure_ascii=False, separators=(",", ":")) + "\n")
    except (ValueError, TypeError, OSError, binascii.Error) as error:
        print(f"Skipped message: {error}", flush=True)

client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, protocol=mqtt.MQTTv5)
client.on_connect = on_connect
client.on_message = on_message
user = os.environ.get("SENSE_MQTT_USER")
if user:
    client.username_pw_set(user, os.environ.get("SENSE_MQTT_PASSWORD", ""))
client.tls_set()
client.connect(HOST, PORT, keepalive=60)
client.loop_forever()
