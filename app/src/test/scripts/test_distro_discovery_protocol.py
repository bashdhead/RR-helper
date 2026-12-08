"""Exercise the production inventory collector without mounting any filesystem."""
import base64
from pathlib import Path
import shlex
import shutil
import subprocess
import tempfile
import unittest


ASSETS = Path(__file__).resolve().parents[2] / "main/assets"
NURA = {
    "type": "linux", "id": "existing-1589b8528802",
    "root": "/data/local/lix/rr-partitions/6aeb94be9054", "existing": "1",
    "family": "nura", "catalog": "existing-linux", "label": "Nura edge",
    "number": "1", "available": "1", "mounted": "0", "running": "0",
    "identity": "64518:2", "request": "/dev/block/sda33",
    "device": "/dev/block/sda33", "deviceId": "259:54",
    "partitionLabel": "linux", "uuid": "01494fe7-d3a5-4761-ad75-07b2b511d801",
    "filesystem": "ext4", "imageOffset": "511705088", "imageBytes": "120957415424",
}


def record(fields, index=1):
    return "".join(f"entry{index}.{key}\t{base64.b64encode(value.encode()).decode()}\n"
                   for key, value in fields.items())


class DiscoveryProtocolTest(unittest.TestCase):
    def collect(self, payload, status=0, error=""):
        source = (ASSETS / "distro-inventory.sh").read_text()
        start = source.index('    output=$(/system/bin/sh "$FILES/distro-discover-block.sh"')
        end = source.index('\ndone\n\nfor windows', start)
        collector = source[start:end].replace("/system/bin/sh", "/bin/sh")
        with tempfile.TemporaryDirectory(prefix="rr-nura-protocol-") as directory:
            root = Path(directory)
            (root / "payload").write_text(payload)
            (root / "error").write_text(error)
            (root / "distro-discover-block.sh").write_text(
                '#!/bin/sh\ncat "$(dirname "$0")/payload"\n'
                'cat "$(dirname "$0")/error" >&2\n' + f"exit {status}\n")
            toolbox = Path(shutil.which("busybox") or root / "toolbox")
            if not toolbox.exists():
                toolbox.write_text('#!/bin/sh\nexec "$@"\n')
                toolbox.chmod(0o700)
            script = (
                f". {shlex.quote(str(ASSETS / 'distro-inspect-common.sh'))}\n"
                f"BB={shlex.quote(str(toolbox))}\nFILES={shlex.quote(directory)}\n"
                'seen_roots=" "\nindex=0\nfor device in /dev/block/sda33; do\n'
                + collector + '\ndone\nprintf "accepted_count=%s\\n" "$index"\n')
            result = subprocess.run(["/bin/sh", "-c", script], capture_output=True,
                                    text=True, timeout=10, check=True)
        values = {}
        for line in result.stdout.splitlines():
            if "\t" in line:
                key, value = line.split("\t", 1)
                values[key] = base64.b64decode(value).decode()
        return values, result

    def assert_nura(self, values):
        self.assertEqual(NURA, {key.removeprefix("system1."): value
                              for key, value in values.items() if key.startswith("system1.")})

    def test_complete_nura_without_footer_is_retained(self):
        values, result = self.collect(record(NURA))
        self.assert_nura(values)
        self.assertIn("accepted_count=1", result.stdout)

    def test_existing_count_footer_remains_compatible(self):
        values, _ = self.collect(record(NURA) + "count\tMQ==\n")
        self.assert_nura(values)

    def test_complete_nura_survives_later_worker_error(self):
        values, result = self.collect(record(NURA), status=2, error="Inspection cleanup failed.\n")
        self.assert_nura(values)
        self.assertIn("Inspection cleanup failed.", result.stderr)
        self.assertIn("exited with status 2", result.stderr)

    def test_missing_identity_fields_are_never_imported(self):
        for field in NURA:
            with self.subTest(field=field):
                partial = {key: value for key, value in NURA.items() if key != field}
                values, result = self.collect(record(partial) + "count\tMQ==\n", status=2)
                self.assertEqual({}, values)
                self.assertIn("accepted_count=0", result.stdout)

    def test_valid_root_survives_another_incomplete_record(self):
        values, result = self.collect(record({"type": "linux"}) + record(NURA, 2), status=2)
        self.assert_nura(values)
        self.assertIn("accepted_count=1", result.stdout)

    def test_storage_only_records_remain_visible(self):
        storage = {key: NURA[key] for key in ("id", "root", "request", "label", "filesystem")}
        storage.update(type="storage", available="0", detail="Encrypted Linux volume.")
        values, _ = self.collect(record(storage))
        self.assertEqual("storage", values["system1.type"])
        self.assertEqual("0", values["system1.available"])
        self.assertNotIn("system1.uuid", values)

    def test_footer_alone_does_not_invent_a_root(self):
        values, result = self.collect("count\tMQ==\n")
        self.assertEqual({}, values)
        self.assertIn("accepted_count=0", result.stdout)

    def test_unknown_record_types_are_rejected(self):
        values, _ = self.collect(record(dict(NURA, type="unexpected")))
        self.assertEqual({}, values)


if __name__ == "__main__":
    unittest.main(verbosity=2)
