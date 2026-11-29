"""Exercise the actual SQLite DDL used by the Android helper."""
import pathlib, re, sqlite3, unittest

class SchemaTests(unittest.TestCase):
    def setUp(self):
        self.db=sqlite3.connect(':memory:')
        self.db.execute('PRAGMA foreign_keys=ON')
        source=pathlib.Path('app/src/main/java/org/classecho/app/Db.java').read_text()
        for ddl in re.findall(r'd\.execSQL\("(CREATE [^"]+)"\)',source):
            self.db.execute(ddl)
        self.db.execute("INSERT INTO lecture(id,title,created,tz) VALUES(1,'Test',123,'Asia/Karachi')")
        self.db.execute("INSERT INTO part(id,lecture,path,base_ms) VALUES(1,1,'audio.pcm',0)")
        self.db.execute("INSERT INTO window(id,lecture,part,idx,start_sample,end_sample,base_ms,silent) VALUES(1,1,1,0,0,16000,0,0)")

    def test_v1_migration_preserves_transcript(self):
        source=pathlib.Path('app/src/main/java/org/classecho/app/Db.java').read_text()
        old=sqlite3.connect(':memory:')
        additions={'lecture': ['course_id', 'course_name', 'course_account'], 'segment': ['speaker', 'speaker_scope'], 'window': ['raw_output', 'model']}
        for ddl in re.findall(r'd\.execSQL\("(CREATE [^"]+)"\)',source):
            if ddl.startswith('CREATE TABLE'):
                for names in additions.values():
                    for name in names:
                        ddl=ddl.replace(","+name+" TEXT NOT NULL DEFAULT ''", '')
            old.execute(ddl)
        old.execute("INSERT INTO lecture(id,title,created,tz) VALUES(1,'Saved',1,'Asia/Karachi')")
        old.execute("INSERT INTO part(id,lecture,path,base_ms) VALUES(1,1,'saved.pcm',0)")
        old.execute("INSERT INTO window(id,lecture,part,idx,start_sample,end_sample,base_ms,silent) VALUES(1,1,1,0,0,16000,0,0)")
        old.execute("INSERT INTO segment(lecture,window,part,idx,start_ms,end_ms,offset_ms,text,original) VALUES(1,1,1,0,0,1000,0,'saved transcript','saved transcript')")
        for ddl in re.findall(r'd\.execSQL\("(ALTER [^"]+)"\)',source):
            old.execute(ddl)
        self.assertEqual(old.execute('SELECT text,speaker,speaker_scope FROM segment').fetchone(), ('saved transcript','',''))
        old.execute("UPDATE segment SET speaker='S01',speaker_scope='W1'")
        old.execute("UPDATE window SET raw_output='[0][S01]saved transcript[1]',model='moss-q4'")
        self.assertEqual(old.execute('SELECT speaker,speaker_scope FROM segment').fetchone(), ('S01','W1'))

    def test_v2_class_migration_preserves_saved_lecture(self):
        source=pathlib.Path('app/src/main/java/org/classecho/app/Db.java').read_text()
        old=sqlite3.connect(':memory:')
        ddl=re.search(r'd\.execSQL\("(CREATE TABLE lecture[^"]+)"\)',source).group(1)
        for name in ['course_id','course_name','course_account']:
            ddl=ddl.replace(","+name+" TEXT NOT NULL DEFAULT ''", '')
        old.execute(ddl)
        old.execute("INSERT INTO lecture(id,title,created,tz,notes) VALUES(1,'Saved',1,'Asia/Karachi','[1]')")
        for ddl in re.findall(r'd\.execSQL\("(ALTER TABLE lecture[^"]+)"\)',source):
            old.execute(ddl)
        self.assertEqual(old.execute('SELECT title,notes,course_id,course_name,course_account FROM lecture').fetchone(), ('Saved','[1]','','',''))
        old.execute("UPDATE lecture SET course_id='math',course_name='Mathematics',course_account='teacher@example.com' WHERE id=1")
        old.execute("UPDATE lecture SET status='analyzing',notes='[2]' WHERE id=1")
        self.assertEqual(old.execute('SELECT course_id,course_name,course_account FROM lecture').fetchone(), ('math','Mathematics','teacher@example.com'))

    def test_checkpoint_unique(self):
        self.db.execute("INSERT INTO unit(lecture,revision,idx,engine,state) VALUES(1,1,0,'extractive','done')")
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute("INSERT INTO unit(lecture,revision,idx,engine,state) VALUES(1,1,0,'extractive','done')")
        self.db.execute("INSERT INTO unit(lecture,revision,idx,engine,state) VALUES(1,2,0,'extractive','pending')")

    def test_deletion_keeps_cancellation_intent(self):
        self.db.execute("INSERT INTO task(id,lecture,taskkey,title,quote,segment_ids,source_rev,origin) VALUES(1,1,'x','Quiz','quote','[1]',1,'manual')")
        self.db.execute("INSERT INTO reminder(id,task,task_revision,fire,title,body,state) VALUES(1,1,1,12345,'Quiz','body','cancel_pending')")
        self.db.execute("INSERT INTO outbox(reminder,op) VALUES(1,'cancel')")
        self.db.execute("DELETE FROM lecture WHERE id=1")
        for table in ('part','window','task'):
            self.assertEqual(self.db.execute(f'SELECT COUNT(*) FROM {table}').fetchone()[0],0)
        self.assertEqual(self.db.execute("SELECT state FROM reminder").fetchone()[0],'cancel_pending')
        self.assertEqual(self.db.execute("SELECT op FROM outbox").fetchone()[0],'cancel')

    def test_unit_result_and_checkpoint_atomic(self):
        self.db.commit()
        try:
            with self.db:
                self.db.execute("INSERT INTO segment(lecture,window,part,idx,start_ms,end_ms,offset_ms,text,original) VALUES(1,1,1,0,0,1000,0,'text','text')")
                self.db.execute("UPDATE window SET state='done' WHERE id=1")
                raise RuntimeError('simulated interrupted transaction')
        except RuntimeError:
            pass
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM segment').fetchone()[0],0)
        self.assertEqual(self.db.execute('SELECT state FROM window').fetchone()[0],'pending')

if __name__=='__main__': unittest.main()
