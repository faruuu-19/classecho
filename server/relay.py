"""Single-process Classroom relay. No email is sent without an explicit /send request.

Run with python server/relay.py. Put secrets in environment variables, never in the APK.
The worker runs independently of the Android app; its data directory must be persistent.
"""
import base64
import hashlib
import hmac
import html
import json
import os
from pathlib import Path
import re
import secrets
import sqlite3
import threading
import time
from contextlib import contextmanager
from datetime import datetime
from email.message import EmailMessage
from urllib.parse import urlencode
from zoneinfo import ZoneInfo

from cryptography.fernet import Fernet
from flask import Flask, jsonify, request
import requests

SCOPES = ["openid", "email",
          "https://www.googleapis.com/auth/classroom.courses.readonly",
          "https://www.googleapis.com/auth/classroom.rosters.readonly",
          "https://www.googleapis.com/auth/classroom.profile.emails",
          "https://www.googleapis.com/auth/drive.file",
          "https://www.googleapis.com/auth/gmail.send"]
GOOGLE_TOKEN = "https://oauth2.googleapis.com/token"
MAX_AUDIO = 2_000_000_000


class Problem(Exception):
    def __init__(self, message, status=400):
        self.message, self.status = message, status


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


class Store:
    def __init__(self, directory, key=None):
        self.root = Path(directory).resolve()
        self.root.mkdir(parents=True, exist_ok=True)
        self.root.chmod(0o700)
        key_file = self.root / "encryption.key"
        if not key:
            if not key_file.exists():
                with key_file.open("xb") as output:
                    output.write(Fernet.generate_key())
                key_file.chmod(0o600)
            key = key_file.read_bytes()
        self.cipher = Fernet(key.encode() if isinstance(key, str) else key)
        self.database = self.root / "relay.sqlite3"
        with self.db() as db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS teachers(id TEXT PRIMARY KEY,email TEXT,tokens TEXT);
                CREATE TABLE IF NOT EXISTS pairs(id TEXT PRIMARY KEY,secret TEXT,state TEXT UNIQUE,
                    verifier TEXT,expires REAL,teacher TEXT,session TEXT);
                CREATE TABLE IF NOT EXISTS sessions(hash TEXT PRIMARY KEY,teacher TEXT,expires REAL);
                CREATE TABLE IF NOT EXISTS drafts(id TEXT PRIMARY KEY,teacher TEXT,created REAL,
                    state TEXT,payload TEXT,audio_bytes INTEGER,audio_sha TEXT,drive_id TEXT,
                    error TEXT DEFAULT '');
                CREATE TABLE IF NOT EXISTS jobs(id INTEGER PRIMARY KEY,draft TEXT,email TEXT,
                    kind TEXT,task TEXT,fire REAL,state TEXT DEFAULT 'pending',attempts INTEGER DEFAULT 0,
                    error TEXT DEFAULT '',message_id TEXT DEFAULT '',
                    UNIQUE(draft,email,kind,task,fire));
            """)
            # A crash during a send has an unknown outcome. Do not silently duplicate it.
            db.execute("UPDATE jobs SET state='uncertain',error='Service restarted during send; check Sent mail' WHERE state='sending'")
            db.execute("UPDATE drafts SET state='failed',error='Service restarted during preparation; retry send' WHERE state='preparing'")
        self.database.chmod(0o600)

    @contextmanager
    def db(self):
        conn = sqlite3.connect(self.database, timeout=30)
        conn.row_factory = sqlite3.Row
        try:
            with conn:
                yield conn
        finally:
            conn.close()

    def seal(self, value):
        return self.cipher.encrypt(json.dumps(value).encode()).decode()

    def open(self, value):
        return json.loads(self.cipher.decrypt(value.encode()))


class Google:
    def __init__(self, store, client_id, secret):
        self.store, self.client_id, self.secret = store, client_id, secret
        self.lock = threading.Lock()

    def exchange(self, fields):
        response = requests.post(GOOGLE_TOKEN, data=dict(fields, client_id=self.client_id,
                                  client_secret=self.secret), timeout=30)
        if not response.ok:
            raise Problem("Google authorization failed. Reconnect the teacher account.", 401)
        return response.json()

    def token(self, teacher):
        with self.lock, self.store.db() as db:
            row = db.execute("SELECT * FROM teachers WHERE id=?", (teacher,)).fetchone()
            if not row:
                raise Problem("Reconnect the teacher account", 401)
            tokens = self.store.open(row["tokens"])
            if tokens["expires_at"] < time.time() + 60:
                if not tokens.get("refresh_token"):
                    raise Problem("Reconnect Google to enable scheduled emails", 401)
                updated = self.exchange({"grant_type": "refresh_token", "refresh_token": tokens["refresh_token"]})
                tokens.update(updated)
                tokens["expires_at"] = time.time() + updated["expires_in"]
                db.execute("UPDATE teachers SET tokens=? WHERE id=?", (self.store.seal(tokens), teacher))
            return tokens["access_token"]

    def call(self, teacher, method, url, **kwargs):
        response = requests.request(method, url, headers={"Authorization": "Bearer " + self.token(teacher)},
                                    timeout=90, **kwargs)
        if not response.ok:
            code = response.status_code
            if code == 403:
                raise Problem("Google denied access. Check teacher permissions, school policy, and quota.", 403)
            raise Problem("Google request failed (" + str(code) + ")", 502)
        return response

    def pages(self, teacher, path, field, params=None):
        result, params = [], dict(params or {})
        while True:
            page = self.call(teacher, "GET", "https://classroom.googleapis.com/v1/" + path, params=params).json()
            result.extend(page.get(field, []))
            token = page.get("nextPageToken")
            if not token:
                return result
            params["pageToken"] = token

    def courses(self, teacher):
        return self.pages(teacher, "courses", "courses", {"teacherId": "me", "courseStates": ["ACTIVE", "ARCHIVED"], "pageSize": 100})

    def roster(self, teacher, course):
        # Do not accept an arbitrary class ID merely because the caller supplied one.
        match = next((c for c in self.courses(teacher) if c["id"] == course), None)
        if not match:
            raise Problem("This account does not teach that class", 403)
        students = self.pages(teacher, "courses/" + course + "/students", "students", {"pageSize": 100})
        found, missing = {}, 0
        for student in students:
            profile = student.get("profile", {})
            email = profile.get("emailAddress", "").strip().lower()
            if not re.fullmatch(r"[^\s@,;<>\r\n]+@[^\s@,;<>\r\n]+\.[^\s@,;<>\r\n]+", email):
                missing += 1
                continue
            found[email] = {"email": email, "name": profile.get("name", {}).get("fullName", email)}
        return {"id": match["id"], "name": match["name"],
                "students": sorted(found.values(), key=lambda s: s["email"]), "missing_emails": missing}

    def upload(self, teacher, draft, audio):
        init = self.call(teacher, "POST", "https://www.googleapis.com/upload/drive/v3/files",
                         params={"uploadType": "resumable", "fields": "id"},
                         json={"name": draft["title"] + ".wav", "mimeType": "audio/wav"})
        location = init.headers.get("Location", "")
        if not location.startswith("https://www.googleapis.com/"):
            raise Problem("Google did not return a valid upload session", 502)
        with audio.open("rb") as stream:
            response = self.call(teacher, "PUT", location, data=stream)
        return response.json()["id"]

    def grant(self, teacher, file_id, email):
        self.call(teacher, "POST", "https://www.googleapis.com/drive/v3/files/" + file_id + "/permissions",
                  params={"sendNotificationEmail": "false"}, json={"type": "user", "role": "reader", "emailAddress": email})

    def send(self, teacher, email, subject, text):
        with self.store.db() as db:
            sender = db.execute("SELECT email FROM teachers WHERE id=?", (teacher,)).fetchone()[0]
        message = EmailMessage()
        message["From"], message["To"], message["Subject"] = sender, email, subject
        message.set_content(text)
        raw = base64.urlsafe_b64encode(message.as_bytes()).decode()
        return self.call(teacher, "POST", "https://gmail.googleapis.com/gmail/v1/users/me/messages/send",
                         json={"raw": raw}).json()["id"]


def validate_content(payload, now=None):
    now = time.time() if now is None else now
    title = str(payload.get("title", "")).strip()
    if not title or len(title) > 200 or "\n" in title or "\r" in title:
        raise Problem("Enter a lecture title under 200 characters")
    notes = payload.get("notes", [])
    if not isinstance(notes, list) or len(notes) > 1000 or any(not isinstance(n, str) or len(n) > 10000 for n in notes):
        raise Problem("Invalid notes")
    zone = str(payload.get("timezone", ""))
    try:
        ZoneInfo(zone)
    except (KeyError, ValueError):
        raise Problem("Invalid timezone")
    tasks, ids = [], set()
    for task in payload.get("tasks", []):
        key = str(task.get("id", ""))
        if not key or key in ids or len(tasks) >= 100:
            raise Problem("Invalid deadline IDs")
        ids.add(key)
        day, at = str(task.get("date", "")), str(task.get("time", ""))
        try:
            if day:
                datetime.strptime(day, "%Y-%m-%d")
            if at:
                datetime.strptime(at, "%H:%M")
            if at and not day:
                raise ValueError()
        except ValueError:
            raise Problem("Invalid deadline date or time")
        name = str(task.get("title", "")).strip()
        if not name or len(name) > 600:
            raise Problem("Invalid deadline title")
        offsets = task.get("offsets", [])
        if not isinstance(offsets, list) or len(offsets) > 4 or any(type(o) is not int or o < 0 or o > 525600 for o in offsets):
            raise Problem("Invalid reminder offsets")
        fires = set()
        if day:
            from datetime import timedelta
            d = datetime.strptime(day, "%Y-%m-%d")
            for offset in offsets:
                if at:
                    dt = datetime.strptime(day + " " + at, "%Y-%m-%d %H:%M") - timedelta(minutes=offset)
                elif offset in (0, 1):
                    dt = d.replace(hour=18 if offset else 8) - timedelta(days=offset)
                else:
                    raise Problem("Date-only reminder must use same day or previous evening")
                fire = dt.replace(tzinfo=ZoneInfo(zone)).timestamp()
                if fire > now:
                    fires.add(fire)
        elif offsets:
            raise Problem("Reminders need a confirmed date")
        tasks.append({"id": key, "title": name, "date": day, "time": at, "fires": sorted(fires)})
    transcript = payload.get("transcript", [])
    if not isinstance(transcript, list) or len(transcript)>10000:
        raise Problem("Invalid transcript")
    clean_transcript=[]
    for segment in transcript:
        if not isinstance(segment, dict) or not isinstance(segment.get("text"), str) or len(segment["text"])>10000:
            raise Problem("Invalid transcript segment")
        start,end=segment.get("start_ms"),segment.get("end_ms")
        if type(start) is not int or type(end) is not int or start<0 or end<start:
            raise Problem("Invalid transcript timestamps")
        clean_transcript.append(dict(start_ms=start,end_ms=end,text=segment["text"]))
    metadata={}
    for field in ["course_name","lecture_date","start_time","end_time"]:
        value=payload.get(field,"")
        if not isinstance(value,str) or len(value)>200 or "\n" in value or "\r" in value:
            raise Problem("Invalid lecture metadata")
        metadata[field]=value
    email = payload.get("email")
    if email is None:
        email = {"subject": ("Class update: " + title)[:200],
                 "introduction": "Dear students,\n\nPlease review the confirmed dates and lecture transcript below. The recording is included for your reference.",
                 "closing": "Please contact your instructor if you need any clarification.\n\nBest regards,\nYour instructor"}
    if not isinstance(email, dict):
        raise Problem("Invalid email draft")
    clean_email = {}
    for field, limit in [("subject", 200), ("introduction", 3000), ("closing", 1500)]:
        value = email.get(field)
        if not isinstance(value, str) or not value.strip() or len(value) > limit or "\x00" in value:
            raise Problem("Invalid email " + field)
        if field == "subject" and ("\n" in value or "\r" in value):
            raise Problem("Email subject must be one line")
        clean_email[field] = value.strip()
    if email.get("format") == "english_summary_v1":
        summary=email.get("summary")
        if not isinstance(summary,str) or not summary.strip() or len(summary)>100000 or "\x00" in summary:
            raise Problem("Review a valid English lecture summary before sending")
        clean_email.update(summary=summary.strip(),format="english_summary_v1")
    return {"title": title, "notes": notes, "timezone": zone, "tasks": tasks, "email": clean_email, "transcript":clean_transcript, **metadata}


def email_date(day):
    if not day:
        return "Date not specified"
    value=datetime.strptime(day,"%Y-%m-%d")
    months=["January","February","March","April","May","June","July","August","September","October","November","December"]
    return f"{value.day} {months[value.month-1]} {value.year}"


def mail_text(payload, link, task=None):
    email = payload.get("email", {})
    closing = email.get("closing", "Best regards,\nYour instructor")
    if task:
        items = ["Dear students,", "", "This is a reminder about the following confirmed date:", "",
                 task["title"], "Date: " + email_date(task["date"]) + (" at " + task["time"] if task["time"] else " (time not specified)"),
                 "Timezone: " + payload["timezone"]]
    else:
        items = ["Important dates and events"]
        if payload["tasks"]:
            items += ["- " + t["title"] + ": " + email_date(t["date"]) +
                      (" at " + t["time"] if t["time"] else " (time not specified)") for t in payload["tasks"]]
        else:
            items += ["No confirmed dates are included in this update."]
        items += ["Timezone: " + payload["timezone"], "", email.get("introduction", "Dear students,\n\nPlease review the class update."),
                  "", "Lecture: " + payload["title"]]
        if email.get("format") == "english_summary_v1":
            items += ["Lecture summary",email["summary"]]
        else:
            items += ["Lecture transcript"]
            for segment in payload.get("transcript", []):
                def stamp(ms):
                    return f"{ms//60000:02d}:{ms//1000%60:02d}"
                items += ["["+stamp(segment["start_ms"])+" – "+stamp(segment["end_ms"])+"] "+segment["text"]]
            if not payload.get("transcript"):
                items += payload["notes"]
    return "\n".join(items + ["", "Recording: " + link, "", closing])


def create_app(directory=None, google=None, clock=time.time):
    app = Flask(__name__)
    app.config["MAX_CONTENT_LENGTH"] = MAX_AUDIO
    store = Store(directory or os.environ.get("CLASSECHO_DATA", "build/classroom-relay"), os.environ.get("CLASSECHO_ENCRYPTION_KEY") or None)
    client_id, secret = os.environ.get("CLASSECHO_GOOGLE_CLIENT_ID", ""), os.environ.get("CLASSECHO_GOOGLE_CLIENT_SECRET", "")
    base = os.environ.get("CLASSECHO_PUBLIC_URL", "http://127.0.0.1:8766").rstrip("/")
    google = google or Google(store, client_id, secret)
    app.store, app.google, app.clock = store, google, clock

    @app.errorhandler(Problem)
    def problem(error):
        return jsonify(error=error.message), error.status

    @app.errorhandler(requests.RequestException)
    def network_error(error):
        return jsonify(error="Google could not be reached. Check connection and delivery status before retrying."), 502

    @app.after_request
    def private(response):
        response.headers["Cache-Control"] = "no-store"
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["Referrer-Policy"] = "no-referrer"
        response.headers["Content-Security-Policy"] = "default-src 'none'; style-src 'unsafe-inline'"
        return response

    def teacher():
        token = request.headers.get("Authorization", "").removeprefix("Bearer ")
        with store.db() as db:
            row = db.execute("SELECT teacher FROM sessions WHERE hash=? AND expires>?", (digest(token), clock())).fetchone()
        if not row:
            raise Problem("Connect the teacher account", 401)
        return row[0]

    def draft_for(id, user):
        with store.db() as db:
            row = db.execute("SELECT * FROM drafts WHERE id=? AND teacher=?", (id, user)).fetchone()
        if not row:
            raise Problem("Lecture delivery not found", 404)
        return row, store.open(row["payload"])

    @app.get("/health")
    def health():
        return jsonify(service="ClassEcho", configured=bool(client_id and secret))

    @app.post("/pair/start")
    def pair_start():
        if not client_id or not secret:
            raise Problem("Teacher sign-in is not configured on this server", 503)
        id, device, state, verifier = (secrets.token_urlsafe(32) for _ in range(4))
        challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
        with store.db() as db:
            db.execute("DELETE FROM pairs WHERE expires<?", (clock(),))
            if db.execute("SELECT COUNT(*) FROM pairs").fetchone()[0] >= 100:
                raise Problem("Too many sign-in requests; try again later", 429)
            db.execute("INSERT INTO pairs(id,secret,state,verifier,expires) VALUES(?,?,?,?,?)", (id, digest(device), state, store.seal(verifier), clock() + 600))
        params = dict(client_id=client_id, redirect_uri=base + "/google/callback", response_type="code", scope=" ".join(SCOPES),
                      access_type="offline", prompt="select_account consent", state=state, code_challenge=challenge, code_challenge_method="S256")
        return jsonify(id=id, secret=device, auth_url="https://accounts.google.com/o/oauth2/v2/auth?" + urlencode(params))

    @app.get("/google/callback")
    def callback():
        state = request.args.get("state", "")
        with store.db() as db:
            row = db.execute("SELECT * FROM pairs WHERE state=? AND expires>? AND teacher IS NULL", (state, clock())).fetchone()
            if not row:
                return ("<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
                        "<title>Restart ClassEcho sign-in</title><style>body{font:18px system-ui;background:#4931ce;color:white;"
                        "padding:32px;line-height:1.6}main{max-width:480px;margin:15vh auto}a{display:inline-block;"
                        "background:white;color:#4931ce;padding:12px 20px;border-radius:16px;text-decoration:none}</style></head>"
                        "<body><main><h1>Start a fresh sign-in</h1><p>This sign-in link expired or was already used. "
                        "Return to ClassEcho to restart. Reloading this page cannot renew it.</p>"
                        "<a href='intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;"
                        "component=org.classecho.app/.MainActivity;end'>Open ClassEcho</a></main></body></html>", 400)
            db.execute("UPDATE pairs SET state=NULL WHERE id=?", (row["id"],))
        if request.args.get("error"):
            raise Problem("Google access was declined. Return to ClassEcho to try again.")
        tokens = google.exchange(dict(code=request.args.get("code", ""), grant_type="authorization_code",
                                      redirect_uri=base + "/google/callback", code_verifier=store.open(row["verifier"])))
        granted = set(tokens.get("scope", "").split())
        if not set(SCOPES[2:]).issubset(granted) or not tokens.get("refresh_token"):
            raise Problem("All requested permissions and offline access are needed. Reconnect from the app.", 403)
        profile_response = requests.get("https://openidconnect.googleapis.com/v1/userinfo",
                                       headers={"Authorization": "Bearer " + tokens["access_token"]}, timeout=30)
        profile_response.raise_for_status()
        profile = profile_response.json()
        if not profile.get("email_verified"):
            raise Problem("Use a verified Google account", 403)
        tokens["expires_at"] = clock() + tokens["expires_in"]
        session = secrets.token_urlsafe(48)
        with store.db() as db:
            db.execute("INSERT OR REPLACE INTO teachers VALUES(?,?,?)", (profile["sub"], profile["email"], store.seal(tokens)))
            db.execute("INSERT INTO sessions VALUES(?,?,?)", (digest(session), profile["sub"], clock() + 30 * 86400))
            db.execute("UPDATE pairs SET teacher=?,session=? WHERE id=?", (profile["sub"], store.seal(session), row["id"]))
        return "<h2>Connected</h2><p>Return to ClassEcho.</p>"

    @app.post("/pair/status")
    def pair_status():
        body = request.get_json()
        with store.db() as db:
            row = db.execute("SELECT * FROM pairs WHERE id=? AND expires>?", (body.get("id"), clock())).fetchone()
            if not row or not hmac.compare_digest(row["secret"], digest(str(body.get("secret", "")))):
                raise Problem("Sign-in expired. Connect again.", 401)
            if not row["teacher"]:
                return jsonify(status="waiting")
            email = db.execute("SELECT email FROM teachers WHERE id=?", (row["teacher"],)).fetchone()[0]
        return jsonify(status="connected", token=store.open(row["session"]), email=email)

    @app.get("/classes")
    def classes():
        return jsonify(classes=[{"id": c["id"], "name": c["name"], "section": c.get("section", ""),
                                "archived": c.get("courseState") == "ARCHIVED"} for c in google.courses(teacher())])

    @app.post("/class/lookup")
    def lookup():
        user, body = teacher(), request.get_json()
        course = str(body.get("course_id", ""))
        if not course:
            code = str(body.get("code", "")).strip().lower()
            if not code:
                raise Problem("Enter a class code")
            course = next((c["id"] for c in google.courses(user) if c.get("enrollmentCode", "").lower() == code), "")
        if not course:
            raise Problem("Class code not found in your teaching classes. Choose the class from the list.", 404)
        return jsonify(google.roster(user, course))

    @app.post("/drafts")
    def create_draft():
        user, body = teacher(), request.get_json()
        content = validate_content(body, clock())
        roster = google.roster(user, str(body.get("course_id", "")))
        if not roster["students"]:
            raise Problem("No student email addresses available for this class")
        content.update(course_id=roster["id"], course_name=roster["name"], students=roster["students"], missing_emails=roster["missing_emails"])
        id = secrets.token_urlsafe(24)
        with store.db() as db:
            db.execute("INSERT INTO drafts(id,teacher,created,state,payload) VALUES(?,?,?,?,?)", (id, user, clock(), "draft", store.seal(content)))
        return jsonify(id=id, email_preview=mail_text(content, "[Private recording link added after upload]"), **content)

    @app.put("/drafts/<id>/audio")
    def audio(id):
        user = teacher()
        row, _ = draft_for(id, user)
        if row["state"] != "draft":
            raise Problem("This delivery is already being prepared or was sent", 409)
        length = request.content_length or 0
        if length < 46 or length > MAX_AUDIO:
            raise Problem("Invalid audio size")
        target = store.root / (id + ".wav")
        temporary = store.root / (id + ".partial")
        sha = hashlib.sha256()
        total = 0
        try:
            with temporary.open("xb") as stream:
                while True:
                    chunk = request.stream.read(256 * 1024)
                    if not chunk:
                        break
                    if total == 0 and (chunk[:4] != b"RIFF" or chunk[8:12] != b"WAVE"):
                        raise Problem("Recording must be a WAV file")
                    total += len(chunk)
                    if total > length:
                        raise Problem("Audio size changed")
                    sha.update(chunk)
                    stream.write(chunk)
            if total != length:
                raise Problem("Recording upload was interrupted")
            temporary.replace(target)
        except FileExistsError:
            raise Problem("An upload is already in progress", 409)
        except Exception:
            temporary.unlink(missing_ok=True)
            raise
        with store.db() as db:
            db.execute("UPDATE drafts SET audio_bytes=?,audio_sha=? WHERE id=?", (total, sha.hexdigest(), id))
        return jsonify(bytes=total, sha256=sha.hexdigest())

    @app.post("/drafts/<id>/send")
    def send_draft(id):
        user = teacher()
        row, payload = draft_for(id, user)
        if row["state"] == "queued":
            return jsonify(status="queued", id=id)
        if row["state"] not in ("draft", "failed"):
            raise Problem("This delivery cannot be sent in its current state", 409)
        if not row["audio_bytes"] or not (store.root / (id + ".wav")).exists():
            raise Problem("Upload the recording first")
        roster = google.roster(user, payload["course_id"])
        if roster["students"] != payload["students"] or roster["missing_emails"] != payload["missing_emails"]:
            raise Problem("The class roster changed. Review a fresh delivery before sending.", 409)
        with store.db() as db:
            if not db.execute("UPDATE drafts SET state='preparing',error='' WHERE id=? AND state IN ('draft','failed')", (id,)).rowcount:
                raise Problem("Already preparing this delivery", 409)
        try:
            file_id = row["drive_id"]
            if not file_id:
                file_id = google.upload(user, payload, store.root / (id + ".wav"))
                with store.db() as db:
                    db.execute("UPDATE drafts SET drive_id=? WHERE id=?", (file_id, id))
            for student in payload["students"]:
                google.grant(user, file_id, student["email"])
            with store.db() as db:
                for student in payload["students"]:
                    email = student["email"]
                    db.execute("INSERT OR IGNORE INTO jobs(draft,email,kind,task,fire) VALUES(?,?,?,?,?)", (id, email, "recording", "", 0))
                    for task in payload["tasks"]:
                        for fire in task["fires"]:
                            if fire > clock():
                                db.execute("INSERT OR IGNORE INTO jobs(draft,email,kind,task,fire) VALUES(?,?,?,?,?)", (id, email, "reminder", task["id"], fire))
                db.execute("UPDATE drafts SET state='queued' WHERE id=?", (id,))
        except Exception:
            with store.db() as db:
                db.execute("UPDATE drafts SET state='failed',error='Preparation failed; no new emails queued' WHERE id=?", (id,))
            raise
        # The uploaded copy is now on Drive. Do not retain a second recording on the relay.
        (store.root / (id + ".wav")).unlink(missing_ok=True)
        return jsonify(status="queued", id=id)

    @app.get("/deliveries")
    def deliveries():
        user = teacher()
        result = []
        with store.db() as db:
            for row in db.execute("SELECT * FROM drafts WHERE teacher=? ORDER BY created DESC LIMIT 50", (user,)):
                counts = {r["state"]: r["n"] for r in db.execute("SELECT state,COUNT(*) n FROM jobs WHERE draft=? GROUP BY state", (row["id"],))}
                recording_counts = {r["state"]: r["n"] for r in db.execute("SELECT state,COUNT(*) n FROM jobs WHERE draft=? AND kind='recording' GROUP BY state", (row["id"],))}
                reminder_counts = {r["state"]: r["n"] for r in db.execute("SELECT state,COUNT(*) n FROM jobs WHERE draft=? AND kind='reminder' GROUP BY state", (row["id"],))}
                payload = store.open(row["payload"])
                result.append(dict(id=row["id"], title=payload["title"], course=payload["course_name"], state=row["state"], counts=counts, recording_counts=recording_counts, reminder_counts=reminder_counts, error=row["error"]))
        return jsonify(deliveries=result)

    @app.post("/drafts/<id>/cancel")
    def cancel(id):
        user = teacher()
        row, _ = draft_for(id, user)
        with store.db() as db:
            if row["state"] == "preparing":
                raise Problem("Wait for delivery preparation to finish", 409)
            db.execute("UPDATE jobs SET state='cancelled' WHERE draft=? AND state='pending'", (id,))
            db.execute("UPDATE drafts SET state='cancelled' WHERE id=?", (id,))
        (store.root / (id + ".wav")).unlink(missing_ok=True)
        return jsonify(status="cancelled")

    @app.post("/disconnect")
    def disconnect():
        user = teacher()
        with store.db() as db:
            db.execute("UPDATE jobs SET state='cancelled' WHERE draft IN (SELECT id FROM drafts WHERE teacher=?) AND state='pending'", (user,))
            db.execute("DELETE FROM sessions WHERE teacher=?", (user,))
            db.execute("DELETE FROM pairs WHERE teacher=?", (user,))
            db.execute("DELETE FROM teachers WHERE id=?", (user,))
        return jsonify(status="disconnected")

    @app.post("/logout")
    def logout():
        teacher()  # Validate the session before removing it.
        token = request.headers.get("Authorization", "").removeprefix("Bearer ")
        with store.db() as db:
            db.execute("DELETE FROM sessions WHERE hash=?", (digest(token),))
        # Signing out on one phone does not cancel scheduled emails or other devices.
        return jsonify(status="signed_out")

    return app


def deliver_one(app):
    store, google, now = app.store, app.google, app.clock()
    with store.db() as db:
        db.execute("BEGIN IMMEDIATE")
        job = db.execute("SELECT j.*,d.teacher,d.payload,d.drive_id FROM jobs j JOIN drafts d ON d.id=j.draft WHERE j.state='pending' AND j.fire<=? AND d.state='queued' ORDER BY j.fire,j.id LIMIT 1", (now,)).fetchone()
        if not job:
            return False
        db.execute("UPDATE jobs SET state='sending',attempts=attempts+1 WHERE id=?", (job["id"],))
    payload = store.open(job["payload"])
    task = next((t for t in payload["tasks"] if t["id"] == job["task"]), None)
    link = "https://drive.google.com/file/d/" + job["drive_id"] + "/view"
    subject = ("Reminder: " + task["title"]) if task else payload.get("email", {}).get("subject", payload["title"])
    try:
        message_id = google.send(job["teacher"], job["email"], subject, mail_text(payload, link, task))
        with store.db() as db:
            db.execute("UPDATE jobs SET state='sent',message_id=? WHERE id=?", (message_id, job["id"]))
    except Exception:
        # The server cannot know whether Gmail accepted a timed-out request. Require review.
        with store.db() as db:
            db.execute("UPDATE jobs SET state='uncertain',error='Check teacher Sent mail before resending' WHERE id=?", (job["id"],))
    return True


def worker(app, stop):
    while not stop.is_set():
        try:
            if not deliver_one(app):
                stop.wait(10)
        except Exception:
            # Keep the scheduler alive; diagnostics never include OAuth tokens or roster data.
            app.logger.error("Delivery worker paused; check service storage and configuration")
            stop.wait(10)


if __name__ == "__main__":
    app = create_app()
    stop = threading.Event()
    thread = threading.Thread(target=worker, args=(app, stop), daemon=True)
    thread.start()
    try:
        from waitress import serve
        serve(app, host=os.environ.get("CLASSECHO_HOST", "127.0.0.1"), port=int(os.environ.get("PORT", "8766")), threads=6)
    finally:
        stop.set()
