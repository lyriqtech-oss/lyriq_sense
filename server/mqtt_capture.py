#!/usr/bin/env python3
"""Subscribe to Lyriq Sense MQTT telemetry and append validated JSON lines locally."""
import base64
import binascii
import json
import hashlib
import shutil
import time
import os
from pathlib import Path
from datetime import datetime, timezone
import paho.mqtt.client as mqtt

HOST = os.environ["SENSE_MQTT_HOST"]
PORT = int(os.environ.get("SENSE_MQTT_PORT", "8883"))
TOPIC = os.environ.get("SENSE_MQTT_TOPIC", "lyriq/sense")
OUTPUT = Path(os.environ.get("SENSE_OUTPUT_DIR", "./data")).resolve()
OUTPUT.mkdir(parents=True, exist_ok=True)
PARTIAL = OUTPUT / ".media_partial"
PARTIAL.mkdir(exist_ok=True)
for stale in PARTIAL.iterdir():
    if stale.is_dir() and time.time() - stale.stat().st_mtime > 86400:
        shutil.rmtree(stale)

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
        if not isinstance(data, dict) or data.get("schema") != 1 or data.get("source") not in ("sensor", "orientation", "gps", "gnss", "gnss_raw", "nmea", "camera", "camera_event", "camera_frame", "camera_media", "connectivity", "ble_scan", "wifi_scan", "device", "audio", "audio_error", "nfc"):
            return
        device_id = data.get("device_id", "")
        if not isinstance(device_id, str) or not device_id or len(device_id) > 64 or not all(c.isalnum() or c == "-" for c in device_id):
            return
        if data.get("source") == "camera_media":
            transfer = data.get("transfer_id", "")
            if not isinstance(transfer, str) or len(transfer) != 36 or not all(
                c in "0123456789abcdef-" for c in transfer
            ):
                return
            total = data.get("total")
            index = data.get("index")
            size = data.get("size_bytes")
            mime = data.get("mime")
            if not all(isinstance(x, int) for x in (total, index, size)) or not (
                1 <= total <= 4167 and 0 <= index < total and 1 <= size <= 100_000_000
            ) or mime not in ("image/jpeg", "video/mp4"):
                return
            encoded = data.get("chunk_base64", "")
            if not isinstance(encoded, str) or len(encoded) > 32000:
                return
            chunk = base64.b64decode(encoded, validate=True)
            if not 1 <= len(chunk) <= 24000:
                return
            folder = PARTIAL / device_id / transfer
            folder.mkdir(parents=True, exist_ok=True)
            (folder / f"{index:05d}.bin").write_bytes(chunk)
            if data.get("final") is True and index == total - 1:
                expected = data.get("sha256", "")
                if not isinstance(expected, str) or len(expected) != 64 or not all(c in "0123456789abcdef" for c in expected):
                    return
                if not all((folder / f"{i:05d}.bin").exists() for i in range(total)):
                    return
                day = datetime.now(timezone.utc).strftime("%Y-%m-%d")
                target = OUTPUT / "camera" / day / device_id
                target.mkdir(parents=True, exist_ok=True)
                suffix = ".jpg" if mime == "image/jpeg" else ".mp4"
                temp = folder / "assembled.tmp"
                digest = hashlib.sha256()
                actual = 0
                with temp.open("wb") as out:
                    for i in range(total):
                        with (folder / f"{i:05d}.bin").open("rb") as part:
                            while block := part.read(32768):
                                actual += len(block)
                                if actual > 100_000_000:
                                    return
                                digest.update(block)
                                out.write(block)
                if actual == size and digest.hexdigest() == expected:
                    temp.replace(target / f"{transfer}{suffix}")
                    shutil.rmtree(folder)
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
