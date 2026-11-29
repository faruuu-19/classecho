import io
import os
import struct
import tempfile
import unittest
from unittest.mock import patch

from relay import Google, Problem, SCOPES, create_app, deliver_one, digest, mail_text, validate_content


class FakeGoogle:
    def __init__(self):
        self.students = [{"name": "Student One", "email": "one@example.edu"}, {"name": "Student Two", "email": "two@example.edu"}]
        self.sent, self.grants, self.uploads = [], [], 0
        self.fail = False

    def courses(self, teacher):
        return [{"id": "course1", "name": "Biology", "enrollmentCode": "abc123"}]

    def roster(self, teacher, course):
        if course != "course1":
            raise Problem("Not a teaching class", 403)
        return dict(id=course, name="Biology", students=self.students, missing_emails=1)

    def upload(self, teacher, payload, audio):
        assert audio.read_bytes()[:4] == b"RIFF"
        self.uploads += 1
        return "private-file"

    def grant(self, teacher, file, email):
        self.grants.append(email)

    def send(self, teacher, email, subject, text):
        if self.fail:
            raise TimeoutError()
        self.sent.append((email, subject, text))
        return "message" + str(len(self.sent))


def wav():
    return b"RIFF" + struct.pack("<I", 40) + b"WAVEfmt " + struct.pack("<IHHIIHH", 16, 1, 1, 16000, 32000, 2, 16) + b"data" + struct.pack("<I", 4) + b"\0" * 4


class RelayTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.google = FakeGoogle()
        self.now = [1795700000.0]
        self.app = create_app(self.temp.name, self.google, lambda: self.now[0])
        self.app.testing = True
        self.client = self.app.test_client()
        self.auth = {"Authorization": "Bearer test-session"}
        with self.app.store.db() as db:
            db.execute("INSERT INTO sessions VALUES(?,?,?)", (digest("test-session"), "teacher", self.now[0] + 86400))
        self.content = dict(course_id="course1", title="Biology lecture", notes=["Cells divide."], timezone="Asia/Karachi",
                            tasks=[dict(id="task1", title="Assignment", date="2027-01-13", time="10:00", offsets=[60])])

    def tearDown(self):
        self.temp.cleanup()

    def draft(self):
        response = self.client.post("/drafts", json=self.content, headers=self.auth)
        self.assertEqual(200, response.status_code)
        return response.json["id"]

    def upload(self, id):
        return self.client.put("/drafts/" + id + "/audio", data=wav(), content_type="audio/wav", headers=self.auth)

    def send(self, id):
        return self.client.post("/drafts/" + id + "/send", json={}, headers=self.auth)

    def test_delivery_progress_separates_recording_from_future_reminders(self):
        draft = self.draft()
        self.assertEqual(200, self.upload(draft).status_code)
        self.assertEqual(200, self.send(draft).status_code)
        delivery = self.client.get('/deliveries', headers=self.auth).json['deliveries'][0]
        self.assertEqual(2, delivery['recording_counts']['pending'])
        self.assertEqual(2, delivery['reminder_counts']['pending'])
        self.assertTrue(deliver_one(self.app))
        self.assertTrue(deliver_one(self.app))
        delivery = self.client.get('/deliveries', headers=self.auth).json['deliveries'][0]
        self.assertEqual({'sent': 2}, delivery['recording_counts'])
        self.assertEqual({'pending': 2}, delivery['reminder_counts'])

    def test_email_preview_matches_reviewed_message_and_confirmed_dates(self):
        self.content['email'] = dict(subject='Biology class update', introduction='Dear students,\nPlease review our class update.', closing='Kind regards,\nYour instructor')
        response=self.client.post('/drafts',json=self.content,headers=self.auth)
        self.assertEqual(200,response.status_code)
        preview=response.json['email_preview']
        self.assertIn('Dear students,',preview)
        self.assertIn('13 January 2027 at 10:00',preview)
        self.assertIn('Kind regards,',preview)
        self.assertIn('[Private recording link added after upload]',preview)
        self.assertEqual([],self.google.sent)
        draft=response.json['id'];self.upload(draft);self.send(draft);deliver_one(self.app)
        self.assertEqual('Biology class update',self.google.sent[0][1])
        self.assertEqual(preview.replace('[Private recording link added after upload]','https://drive.google.com/file/d/private-file/view'),self.google.sent[0][2])

    def test_email_subject_rejects_header_injection(self):
        self.content['email']=dict(subject='Update\nBcc: other@example.com',introduction='Dear students',closing='Thanks')
        response=self.client.post('/drafts',json=self.content,headers=self.auth)
        self.assertEqual(400,response.status_code)
        self.assertEqual([],self.google.sent)

    def test_summary_email_uses_reviewed_english_summary_not_transcript(self):
        self.content['email']=dict(subject='Biology update',introduction='Dear students,',closing='Regards',summary='Cells contain specialized structures.',format='english_summary_v1')
        self.content['transcript']=[dict(start_ms=0,end_ms=1000,text='Unedited original transcript wording')]
        response=self.client.post('/drafts',json=self.content,headers=self.auth)
        self.assertEqual(200,response.status_code)
        preview=response.json['email_preview']
        self.assertIn('Cells contain specialized structures.',preview)
        self.assertNotIn('Unedited original transcript wording',preview)
        self.assertLess(preview.index('13 January 2027'),preview.index('Lecture summary'))
        self.assertEqual([],self.google.sent)
        self.content['email']['summary']=''
        self.assertEqual(400,self.client.post('/drafts',json=self.content,headers=self.auth).status_code)

    def test_email_puts_dates_before_complete_timestamped_transcript(self):
        self.content['transcript']=[dict(start_ms=1000,end_ms=4000,text='First spoken sentence.'),dict(start_ms=5000,end_ms=7000,text='Second spoken sentence.')]
        self.content.update(course_name='Biology B',lecture_date='2026-11-27',start_time='14:18',end_time='14:19')
        response=self.client.post('/drafts',json=self.content,headers=self.auth)
        self.assertEqual(200,response.status_code)
        body=response.json['email_preview']
        self.assertLess(body.index('13 January 2027'),body.index('Lecture transcript'))
        self.assertIn('[00:01 – 00:04] First spoken sentence.',body)
        self.assertIn('[00:05 – 00:07] Second spoken sentence.',body)
        self.assertEqual([],self.google.sent)

    def test_private_routes_require_a_session(self):
        self.assertEqual(401, self.client.get("/classes").status_code)
        self.assertEqual(401, self.client.post("/drafts", json=self.content).status_code)

    def test_lookup_only_teacher_classes(self):
        response = self.client.post("/class/lookup", json={"code": "ABC123"}, headers=self.auth)
        self.assertEqual(2, len(response.json["students"]))
        self.assertEqual(1, response.json["missing_emails"])
        self.assertEqual(403, self.client.post("/class/lookup", json={"course_id": "other"}, headers=self.auth).status_code)

    def test_preview_does_not_upload_share_or_send(self):
        id = self.draft()
        self.assertEqual([], self.google.sent)
        self.assertEqual([], self.google.grants)
        self.assertEqual(0, self.google.uploads)
        self.assertFalse(deliver_one(self.app))

    def test_requires_recording_before_send(self):
        self.assertEqual(400, self.send(self.draft()).status_code)

    def test_upload_validates_wav(self):
        id = self.draft()
        bad = self.client.put("/drafts/" + id + "/audio", data=b"x" * 48, headers=self.auth)
        self.assertEqual(400, bad.status_code)
        self.assertEqual(200, self.upload(id).status_code)

    def test_send_queues_once_and_grants_private_access(self):
        id = self.draft()
        self.upload(id)
        self.assertEqual(200, self.send(id).status_code)
        self.assertEqual(200, self.send(id).status_code)
        self.assertEqual(1, self.google.uploads)
        self.assertEqual(["one@example.edu", "two@example.edu"], self.google.grants)
        with self.app.store.db() as db:
            self.assertEqual(4, db.execute("SELECT COUNT(*) FROM jobs").fetchone()[0])
        self.assertFalse((self.app.store.root / (id + ".wav")).exists())

    def test_roster_changes_require_new_review(self):
        id = self.draft()
        self.upload(id)
        self.google.students = [{"name": "New Student", "email": "new@example.edu"}]
        self.assertEqual(409, self.send(id).status_code)
        self.assertEqual([], self.google.grants)

    def test_recipient_isolation_and_future_schedule(self):
        id = self.draft()
        self.upload(id)
        self.send(id)
        self.assertTrue(deliver_one(self.app))
        self.assertTrue(deliver_one(self.app))
        self.assertFalse(deliver_one(self.app))
        self.assertEqual(2, len(self.google.sent))
        self.assertNotIn("two@example.edu", self.google.sent[0][2])
        self.assertIn("https://drive.google.com/file/d/private-file/view", self.google.sent[0][2])
        with self.app.store.db() as db:
            self.now[0] = db.execute("SELECT MAX(fire) FROM jobs").fetchone()[0] + 1
        self.assertTrue(deliver_one(self.app))
        self.assertTrue(self.google.sent[-1][1].startswith("Reminder:"))

    def test_unknown_send_outcome_does_not_retry_automatically(self):
        id = self.draft()
        self.upload(id)
        self.send(id)
        self.google.fail = True
        deliver_one(self.app)
        with self.app.store.db() as db:
            self.assertEqual(1, db.execute("SELECT COUNT(*) FROM jobs WHERE state='uncertain'").fetchone()[0])
        deliver_one(self.app)
        self.assertFalse(deliver_one(self.app))

    def test_cancel_prevents_pending_emails(self):
        id = self.draft()
        self.upload(id)
        self.send(id)
        self.assertEqual(200, self.client.post("/drafts/" + id + "/cancel", json={}, headers=self.auth).status_code)
        self.now[0] += 86400 * 365
        self.assertFalse(deliver_one(self.app))

    def test_another_teacher_cannot_read_or_send_a_draft(self):
        id = self.draft()
        with self.app.store.db() as db:
            db.execute("INSERT INTO sessions VALUES(?,?,?)", (digest("other"), "other-teacher", self.now[0] + 86400))
        response = self.client.post("/drafts/" + id + "/send", json={}, headers={"Authorization": "Bearer other"})
        self.assertEqual(404, response.status_code)

    def test_disconnect_cancels_jobs_and_revokes_app_sessions(self):
        id = self.draft()
        self.upload(id)
        self.send(id)
        self.assertEqual(200, self.client.post("/disconnect", json={}, headers=self.auth).status_code)
        self.assertFalse(deliver_one(self.app))
        self.assertEqual(401, self.client.get("/classes", headers=self.auth).status_code)

    def test_missing_date_and_invalid_dates_rejected_for_reminders(self):
        for date in ("", "2027-02-31"):
            self.content["tasks"][0]["date"] = date
            self.assertEqual(400, self.client.post("/drafts", json=self.content, headers=self.auth).status_code)

    def test_past_fires_are_not_scheduled(self):
        result = validate_content(self.content, now=2000000000)
        self.assertEqual([], result["tasks"][0]["fires"])

    def test_scope_and_offline_configuration_fail_clearly(self):
        with patch.dict(os.environ, {"CLASSECHO_GOOGLE_CLIENT_ID": "", "CLASSECHO_GOOGLE_CLIENT_SECRET": ""}):
            app = create_app(self.temp.name + "/unconfigured", self.google)
            self.assertEqual(503, app.test_client().post("/pair/start", json={}).status_code)

    def test_pagination_reads_every_page(self):
        google = Google(self.app.store, "", "")
        class Response:
            def __init__(self, page): self.page = page
            def json(self): return self.page
        with patch.object(google, "call", side_effect=[Response({"students": [1], "nextPageToken": "next"}), Response({"students": [2]})]) as call:
            self.assertEqual([1, 2], google.pages("teacher", "courses/1/students", "students"))
            self.assertEqual("next", call.call_args.kwargs["params"]["pageToken"])

    def test_sign_out_only_revokes_this_device(self):
        id = self.draft()
        self.upload(id)
        self.send(id)
        with self.app.store.db() as db:
            db.execute("INSERT INTO sessions VALUES(?,?,?)", (digest("second-device"), "teacher", self.now[0] + 86400))
        self.assertEqual(200, self.client.post("/logout", json={}, headers=self.auth).status_code)
        self.assertEqual(401, self.client.get("/classes", headers=self.auth).status_code)
        self.assertEqual(200, self.client.get("/classes", headers={"Authorization": "Bearer second-device"}).status_code)
        self.assertTrue(deliver_one(self.app))

    def test_classes_include_sections_and_archived_state(self):
        with patch.object(self.google, "courses", return_value=[{"id": "archived", "name": "Biology", "section": "B", "courseState": "ARCHIVED"}]):
            response = self.client.get("/classes", headers=self.auth)
        self.assertEqual([dict(id="archived", name="Biology", section="B", archived=True)], response.json["classes"])

    def test_real_google_filters_courses_by_current_teacher(self):
        google = Google(self.app.store, "", "")
        with patch.object(google, "pages", return_value=[]) as pages:
            google.courses("some-teacher")
        self.assertEqual("some-teacher", pages.call_args.args[0])
        self.assertEqual("me", pages.call_args.args[3]["teacherId"])
        self.assertIn("ARCHIVED", pages.call_args.args[3]["courseStates"])

    def test_real_google_refuses_a_class_not_taught_by_account(self):
        google = Google(self.app.store, "", "")
        with patch.object(google, "courses", return_value=[{"id": "teacher-course"}]), patch.object(google, "pages") as pages:
            with self.assertRaises(Problem):
                google.roster("teacher", "someone-elses-course")
            pages.assert_not_called()

    def test_multiple_teachers_have_independent_delivery_lists(self):
        first = self.draft()
        other = {"Authorization": "Bearer teacher-two-session"}
        with self.app.store.db() as db:
            db.execute("INSERT INTO sessions VALUES(?,?,?)", (digest("teacher-two-session"), "teacher-two", self.now[0] + 86400))
        content = dict(self.content, title="Teacher two lecture")
        response = self.client.post("/drafts", json=content, headers=other)
        self.assertEqual(200, response.status_code)
        second = response.json["id"]
        self.assertEqual([first], [d["id"] for d in self.client.get("/deliveries", headers=self.auth).json["deliveries"]])
        self.assertEqual([second], [d["id"] for d in self.client.get("/deliveries", headers=other).json["deliveries"]])
        self.assertEqual(404, self.client.put("/drafts/" + first + "/audio", data=wav(), headers=other).status_code)
        self.assertEqual(404, self.client.post("/drafts/" + second + "/cancel", json={}, headers=self.auth).status_code)


class GoogleSignInTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.google = FakeGoogle()
        self.google.exchange = lambda fields: dict(access_token=fields["code"], refresh_token="refresh-" + fields["code"],
                                                  scope=" ".join(SCOPES), expires_in=3600)
        with patch.dict(os.environ, {"CLASSECHO_GOOGLE_CLIENT_ID": "shared-app-client", "CLASSECHO_GOOGLE_CLIENT_SECRET": "private-app-secret"}):
            self.app = create_app(self.temp.name, self.google)
        self.client = self.app.test_client()

    def tearDown(self):
        self.temp.cleanup()

    def pair(self):
        from urllib.parse import urlparse, parse_qs
        response = self.client.post("/pair/start", json={})
        self.assertEqual(200, response.status_code)
        pair = response.json
        pair["params"] = parse_qs(urlparse(pair["auth_url"]).query)
        return pair

    def connect(self, pair, sub):
        class Profile:
            def raise_for_status(self): pass
            def json(self): return dict(sub=sub, email=sub + "@example.edu", email_verified=True)
        with patch("relay.requests.get", return_value=Profile()):
            return self.client.get("/google/callback", query_string={"state": pair["params"]["state"][0], "code": sub})

    def test_one_app_configuration_supports_multiple_google_accounts(self):
        first, second = self.pair(), self.pair()
        self.assertEqual(["select_account consent"], first["params"]["prompt"])
        self.assertEqual(first["params"]["client_id"], second["params"]["client_id"])
        self.assertNotIn("private-app-secret", first["auth_url"])
        self.assertEqual(200, self.connect(first, "teacher-one").status_code)
        self.assertEqual(200, self.connect(second, "teacher-two").status_code)
        a = self.client.post("/pair/status", json=first).json
        b = self.client.post("/pair/status", json=second).json
        self.assertNotEqual(a["token"], b["token"])
        self.assertEqual("teacher-one@example.edu", a["email"])
        self.assertEqual("teacher-two@example.edu", b["email"])
        with self.app.store.db() as db:
            self.assertEqual(2, db.execute("SELECT COUNT(*) FROM teachers").fetchone()[0])
            self.assertEqual("teacher-one", db.execute("SELECT teacher FROM sessions WHERE hash=?", (digest(a["token"]),)).fetchone()[0])

    def test_pair_secret_cannot_claim_another_teachers_connection(self):
        first, second = self.pair(), self.pair()
        self.connect(first, "teacher-one")
        response = self.client.post("/pair/status", json=dict(id=first["id"], secret=second["secret"]))
        self.assertEqual(401, response.status_code)

    def test_expired_callback_gives_recovery_page_without_exchanging_code(self):
        response = self.client.get('/google/callback?state=expired&code=unused')
        self.assertEqual(400, response.status_code)
        self.assertTrue(response.content_type.startswith('text/html'))
        self.assertIn(b'Open ClassEcho', response.data)
        self.assertNotIn(b'unused', response.data)

    def test_callback_state_is_required_and_single_use(self):
        pair = self.pair()
        self.assertEqual(400, self.client.get("/google/callback?state=made-up&code=any").status_code)
        self.assertEqual(200, self.connect(pair, "teacher-one").status_code)
        self.assertEqual(400, self.connect(pair, "teacher-one").status_code)

    def test_declined_permissions_never_connect_the_account(self):
        pair = self.pair()
        response = self.client.get("/google/callback", query_string={"state": pair["params"]["state"][0], "error": "access_denied"})
        self.assertEqual(400, response.status_code)
        self.assertEqual("waiting", self.client.post("/pair/status", json=pair).json["status"])


if __name__ == "__main__":
    unittest.main()
