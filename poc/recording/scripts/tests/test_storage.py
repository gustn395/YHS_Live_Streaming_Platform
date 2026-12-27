"""storage.py의 정리·복구와 유출 점검 판정 테스트. S3만 메모리 대역으로 바꾼다(실제 SeaweedFS·R2 확인을 대신하지 않는다)."""
import contextlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

from boto3.exceptions import S3UploadFailedError
from botocore.exceptions import ClientError

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import storage  # noqa: E402


class FakeS3:
    def __init__(self, buckets, broken=False):
        self.buckets, self.uploads, self.broken = {k: set(v) for k, v in buckets.items()}, {}, broken

    def _bucket(self, name):
        if name not in self.buckets:
            raise ClientError({"Error": {"Code": "NoSuchBucket"}, "ResponseMetadata": {"HTTPStatusCode": 404}}, "op")
        return self.buckets[name]

    def list_objects_v2(self, Bucket, Prefix):
        found = [{"Key": k} for k in sorted(self._bucket(Bucket)) if k.startswith(Prefix)]
        return {"KeyCount": len(found), **({"Contents": found} if found else {})}

    def list_multipart_uploads(self, Bucket, Prefix):
        self._bucket(Bucket)
        return {"Uploads": [{"Key": k, "UploadId": i} for i, (b, k) in self.uploads.items() if b == Bucket and k.startswith(Prefix)]}

    def abort_multipart_upload(self, Bucket, Key, UploadId):
        del self.uploads[UploadId]

    def delete_object(self, Bucket, Key):
        if not self.broken:
            self._bucket(Bucket).discard(Key)

    def delete_bucket(self, Bucket):
        if self._bucket(Bucket):
            raise ClientError({"Error": {"Code": "BucketNotEmpty"}, "ResponseMetadata": {"HTTPStatusCode": 409}}, "op")
        del self.buckets[Bucket]


class Recovery(unittest.TestCase):
    """감시기가 측정을 강제 종료해 finally가 실행되지 않은 뒤의 수동 정리."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        quiet = contextlib.redirect_stdout(io.StringIO())
        quiet.__enter__()
        self.addCleanup(quiet.__exit__, None, None, None)

    def recover(self, s3, record, endpoint="https://a.example"):
        return storage.recover(record, connect=lambda target: s3, endpoint_of=lambda target: endpoint)

    def test_record_holds_no_credentials_or_signed_url(self):
        record = storage.save_record("r2", "bucket", "rc-be-01/x/", "https://a.example", self.folder)
        data = json.loads(record.read_text(encoding="utf-8"))
        self.assertEqual({"target", "bucket", "prefix", "endpoint_sha256"}, set(data))
        self.assertNotIn("a.example", record.read_text(encoding="utf-8"))

    def test_removes_only_the_data_of_the_recorded_run_then_the_record(self):
        s3 = FakeS3({"bucket": {"rc-be-01/x/final.mp4", "rc-be-01/y/final.mp4", "other"}})
        s3.uploads = {"u1": ("bucket", "rc-be-01/x/partial.mp4"), "u2": ("bucket", "rc-be-01/y/partial.mp4")}
        record = storage.save_record("r2", "bucket", "rc-be-01/x/", "https://a.example", self.folder)
        self.assertEqual(0, self.recover(s3, record))
        self.assertEqual({"rc-be-01/y/final.mp4", "other"}, s3.buckets["bucket"])
        self.assertEqual({"u2"}, set(s3.uploads))
        self.assertFalse(record.exists())

    def test_keeps_the_record_when_something_is_left(self):
        record = storage.save_record("r2", "bucket", "rc-be-01/x/", "https://a.example", self.folder)
        self.assertEqual(1, self.recover(FakeS3({"bucket": {"rc-be-01/x/final.mp4"}}, broken=True), record))
        self.assertTrue(record.exists())

    def test_does_not_call_another_account_clean(self):
        s3 = FakeS3({"bucket": set()})
        record = storage.save_record("r2", "bucket", "rc-be-01/x/", "https://a.example", self.folder)
        self.assertEqual(1, self.recover(s3, record, endpoint="https://b.example"))
        self.assertTrue(record.exists())

    def test_removes_the_seaweedfs_bucket_made_for_the_run(self):
        s3 = FakeS3({"recording-poc-1": {"rc-be-01/x/final.mp4"}, "keep": set()})
        record = storage.save_record("seaweedfs", "recording-poc-1", "rc-be-01/x/", "https://a.example", self.folder)
        self.assertEqual(0, self.recover(s3, record))
        self.assertEqual({"keep"}, set(s3.buckets))
        self.assertFalse(record.exists())

    def test_a_seaweedfs_run_killed_before_its_bucket_was_made_is_clean(self):
        record = storage.save_record("seaweedfs", "recording-poc-1", "rc-be-01/x/", "https://a.example", self.folder)
        self.assertEqual(0, self.recover(FakeS3({}), record))
        self.assertFalse(record.exists())

    def test_a_missing_r2_bucket_is_a_failure(self):
        record = storage.save_record("r2", "bucket", "rc-be-01/x/", "https://a.example", self.folder)
        self.assertEqual(1, self.recover(FakeS3({}), record))
        self.assertTrue(record.exists())


class InputFile(unittest.TestCase):
    def test_a_missing_file_fails_before_anything_is_created(self):
        def connect(target):
            raise AssertionError("파일을 확인하기 전에 Storage에 접속했다")
        with self.assertRaises(OSError):
            storage.measure("seaweedfs", Path("없는 파일.mp4"), connect=connect)


class LeakVerdict(unittest.TestCase):
    REACHED = json.dumps({"leakProbe": "navigation_failed", "urlInError": True})

    def test_passes_only_when_the_browser_failed_on_the_intended_url(self):
        self.assertEqual([], storage.leak_problems(self.REACHED, 1, [], 0))

    def test_a_browser_that_failed_earlier_is_not_a_pass(self):
        for stdout in ("", "not json", json.dumps({"leakProbe": "navigation_failed", "urlInError": False})):
            self.assertTrue(storage.leak_problems(stdout, 1, [], 0), stdout)

    def test_a_browser_that_did_not_fail_is_not_a_pass(self):
        self.assertTrue(storage.leak_problems(self.REACHED, 0, [], 0))

    def test_a_found_secret_is_a_failure(self):
        self.assertTrue(storage.leak_problems(self.REACHED, 1, ["signature"], 0))
        self.assertTrue(storage.leak_problems(self.REACHED, 1, [], 1))


class DeletionCheck(unittest.TestCase):
    def check(self, before, after):
        answers = iter([(before, {}, b""), (after[0], {}, f"<Code>{after[1]}</Code>".encode())])
        events = []
        result = storage.deletion_check(sign=lambda: events.append("sign") or "url", fetch=lambda url: next(answers), delete=lambda: events.append("delete"))
        self.assertEqual(["sign", "delete"], events, "검사 직전에 새로 발급하고, 접근을 확인한 뒤 지운다")
        return result

    def test_confirms_access_before_and_absence_after(self):
        self.assertEqual({"before": 206, "after": 404, "code": "NoSuchKey", "verified": True}, self.check(206, (404, "NoSuchKey")))

    def test_an_expired_url_or_a_url_that_never_worked_proves_nothing(self):
        self.assertFalse(self.check(206, (403, "ExpiredRequest"))["verified"])
        self.assertFalse(self.check(403, (404, "NoSuchKey"))["verified"])


class CommandLine(unittest.TestCase):
    def test_hides_the_signature_when_an_upload_fails(self):
        def upload():
            raise S3UploadFailedError("Failed: http://127.0.0.1/b/k?X-Amz-Signature=0123456789abcdef0123")

        with contextlib.redirect_stderr(io.StringIO()) as err:
            self.assertEqual(1, storage.cli(upload))
        self.assertIn("S3UploadFailedError", err.getvalue())
        self.assertNotIn("0123456789abcdef", err.getvalue())


if __name__ == "__main__":
    unittest.main()
