#!/usr/bin/env python3
"""Offline regression tests using a temporary TEST ONLY PGP identity, never a production key.

Run after central_release.py build, or set NORDS_CENTRAL_TEST_BUILD=1 to generate
an ephemeral key and exercise the real Gradle signing + staging + ZIP pipeline.
No command contacts Central or a keyserver. Test keys are removed on exit.
"""
import argparse
import contextlib
import datetime as dt
import io
import copy
import hashlib
import json
import os
import re
import secrets
import shutil
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import central_release as release


class CentralReleaseTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix='nords-central-test-')
        cls.addClassCleanup(cls.temp.cleanup)
        cls.work = Path(cls.temp.name)
        cls.home = cls.work / 'gnupg'
        cls.home.mkdir(mode=0o700)
        cls.base = ['gpg', '--no-options', '--homedir', str(cls.home), '--batch', '--pinentry-mode', 'loopback']
        cls.addClassCleanup(lambda: subprocess.run(['gpgconf', '--homedir', str(cls.home), '--kill', 'gpg-agent'], capture_output=True))
        if os.environ.get('NORDS_CENTRAL_TEST_BUILD') == '1':
            password = secrets.token_urlsafe(32)
            uid = 'NordsAI TEST ONLY <test@publishing.invalid>'
            subprocess.run(cls.base + ['--passphrase-fd', '0', '--quick-generate-key', uid, 'rsa2048', 'sign', '1d'],
                           input=password, capture_output=True, text=True, check=True)
            listing = subprocess.check_output(cls.base + ['--with-colons', '--list-keys'], text=True, stderr=subprocess.DEVNULL)
            cls.fpr = next(line.split(':')[9] for line in listing.splitlines() if line.startswith('fpr:'))
            secret = subprocess.run(cls.base + ['--passphrase-fd', '0', '--armor', '--export-secret-keys', cls.fpr],
                                    input=password, capture_output=True, text=True, check=True).stdout
            cls.public = cls.work / 'public.asc'
            cls.public.write_bytes(subprocess.check_output(cls.base + ['--armor', '--export', cls.fpr]))
            env = os.environ.copy()
            # Test identity stays only in this subprocess environment; never written to project files.
            env.update({'NORDS_SIGNING_KEY': secret, 'NORDS_SIGNING_PASSWORD': password})
            command = ['python3', str(release.ROOT / 'tools/central_release.py'), 'build', '--test-only',
                       '--public-key', str(cls.public), '--fingerprint', cls.fpr]
            log = release.ROOT / 'output/central-test-only-build.log'
            log.parent.mkdir(exist_ok=True)
            with log.open('w') as stream:
                subprocess.run(command, cwd=release.ROOT, env=env, stdout=stream, stderr=subprocess.STDOUT, check=True)
            shutil.copy2(cls.public, release.ROOT / 'output/central-test-only/verification-public.asc')
            cls.bundle = release.ROOT / f'output/central-test-only/{release.ARTIFACT}-{release.version()}-central.zip'
        else:
            cls.public = Path(os.environ['NORDS_CENTRAL_TEST_PUBLIC_KEY'])
            cls.fpr = os.environ['NORDS_CENTRAL_TEST_FINGERPRINT']
            cls.bundle = Path(os.environ.get('NORDS_CENTRAL_TEST_BUNDLE', str(release.ROOT / f'output/central/{release.ARTIFACT}-{release.version()}-central.zip')))
        cls.report = release.verify_bundle(cls.bundle, cls.public, cls.fpr)

    def changed_bundle(self, transform):
        temporary = tempfile.TemporaryDirectory(dir=self.work)
        self.addCleanup(temporary.cleanup)
        target = Path(temporary.name) / 'changed.zip'
        with zipfile.ZipFile(self.bundle) as source:
            entries = {name: source.read(name) for name in source.namelist()}
        transform(entries)
        with zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED) as archive:
            for name, data in entries.items():
                archive.writestr(name, data)
        return target

    def verify(self, bundle):
        return release.verify_bundle(bundle, self.public, self.fpr)

    def test_real_gradle_publication_verifies_all_payloads(self):
        self.assertEqual(self.report['artifacts_verified'], 5)
        self.assertEqual(self.report['checksums_verified'], 20)
        self.assertEqual(self.report['metadata']['groupId'], 'ai.nords')

    def test_checksum_corruption_is_rejected(self):
        def corrupt(entries):
            name = next(name for name in entries if name.endswith('.aar.sha256'))
            entries[name] = b'0' * 64
        with self.assertRaisesRegex(ValueError, 'Checksum mismatch'):
            self.verify(self.changed_bundle(corrupt))

    def test_payload_tamper_even_with_recomputed_checksums_is_rejected(self):
        def corrupt(entries):
            name = next(name for name in entries if name.endswith('.aar'))
            entries[name] += b'tampered'
            for algorithm in ('md5', 'sha1', 'sha256', 'sha512'):
                entries[name + '.' + algorithm] = hashlib.new(algorithm, entries[name]).hexdigest().encode()
        with self.assertRaisesRegex(ValueError, 'PGP signature verification failed'):
            self.verify(self.changed_bundle(corrupt))

    def test_foreign_publisher_fingerprint_is_rejected(self):
        with self.assertRaisesRegex(ValueError, 'pinned primary fingerprint'):
            release.verify_bundle(self.bundle, self.public, '0' * 40)

    def test_missing_signature_is_rejected(self):
        def remove(entries):
            del entries[next(name for name in entries if name.endswith('.aar.asc'))]
        with self.assertRaisesRegex(ValueError, 'Missing or unexpected'):
            self.verify(self.changed_bundle(remove))

    def test_extra_file_is_rejected(self):
        def extra(entries):
            entries['unexpected-secret.asc'] = b'test'
        with self.assertRaisesRegex(ValueError, 'Bundle path does not match'):
            self.verify(self.changed_bundle(extra))

    def test_path_traversal_is_rejected(self):
        def extra(entries):
            entries['../outside'] = b'test'
        with self.assertRaisesRegex(ValueError, 'Invalid bundle path'):
            self.verify(self.changed_bundle(extra))

    def test_wrong_gav_directory_is_rejected(self):
        def rename(entries):
            moved = {name.replace('ai/nords/', 'other/nords/', 1): body for name, body in entries.items()}
            entries.clear()
            entries.update(moved)
        with self.assertRaisesRegex(ValueError, 'Bundle path does not match'):
            self.verify(self.changed_bundle(rename))

    def test_public_only_key_is_required(self):
        private = self.work / 'not-public.asc'
        private.write_text('-----BEGIN PGP PRIVATE KEY BLOCK-----\nTEST ONLY')
        with self.assertRaisesRegex(ValueError, 'public-only key'):
            release.verify_bundle(self.bundle, private, self.fpr)

    def test_test_metadata_cannot_be_uploaded(self):
        metadata = copy.deepcopy(self.report['metadata'])
        metadata['developer_name'] = 'TEST ONLY'
        args = argparse.Namespace(bundle=self.bundle, public_key=self.public, fingerprint=self.fpr)
        with patch.object(release, 'verify_bundle', return_value={'metadata': metadata}), patch.object(release, 'portal_request') as request:
            with self.assertRaisesRegex(ValueError, 'cannot be uploaded'):
                release.upload(args)
            request.assert_not_called()

    def test_placeholder_license_cannot_be_uploaded(self):
        metadata = copy.deepcopy(self.report['metadata'])
        metadata.update({'developer_name': 'Publisher', 'developer_email': 'owner@nords.ai',
                         'license_name': 'NordsAI SDK Terms', 'license_url': 'https://REPLACE_WITH_LICENSE_URL'})
        with self.assertRaisesRegex(ValueError, 'cannot be uploaded'):
            release.live_metadata(metadata)

    def test_upload_is_user_managed_and_never_calls_publish(self):
        metadata = copy.deepcopy(self.report['metadata'])
        metadata.update({'developer_name': 'Publisher', 'developer_email': 'owner@nords.ai',
                         'license_name': 'NordsAI SDK Terms', 'license_url': 'https://nords.ai/terms'})
        args = argparse.Namespace(bundle=self.bundle, public_key=self.public, fingerprint=self.fpr)
        deployment = b'99999999-9999-4999-8999-999999999999'
        with tempfile.TemporaryDirectory(dir=self.work) as temp:
            with patch.object(release, 'ROOT', Path(temp)), patch.object(release, 'verify_bundle', return_value={'metadata': metadata, 'bundle_sha256': 'test'}):
                with patch.object(release, 'portal_request', return_value=deployment) as request:
                    with contextlib.redirect_stdout(io.StringIO()):
                        release.upload(args)
        request.assert_called_once()
        self.assertIn('publishingType=USER_MANAGED', request.call_args.args[0])
        self.assertNotIn('AUTOMATIC', request.call_args.args[0])
        self.assertIn('name="bundle"', request.call_args.args[1].decode(errors='replace'))

    def test_missing_portal_credentials_fail_without_network(self):
        with patch.dict(os.environ, {'NORDS_CENTRAL_USERNAME': '', 'NORDS_CENTRAL_PASSWORD': ''}):
            with self.assertRaisesRegex(ValueError, 'user-token credentials'):
                release.portal_request('status?id=test', b'', 'application/json')

    def test_redirects_do_not_forward_publisher_credentials(self):
        with self.assertRaisesRegex(ValueError, 'redirects are not followed'):
            release.NoRedirect().redirect_request(None, None, 307, '', {}, 'https://untrusted.invalid/')


if __name__ == '__main__':
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(CentralReleaseTests)
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    if os.environ.get('NORDS_CENTRAL_TEST_BUILD') == '1':
        summary = {
            'date': dt.datetime.now(dt.timezone.utc).date().isoformat(), 'tests': result.testsRun, 'failures': len(result.failures), 'errors': len(result.errors),
            'test_only_ephemeral_key': True, 'production_key_created': False, 'portal_contacted': False,
            'published': False, 'signed_artifacts': 5, 'checksums': 20,
            'scope': 'Real Gradle signing/staging/bundle plus negative verification and mocked Portal HTTP contract',
        }
        (release.ROOT / 'verification/central-publishing.json').write_text(json.dumps(summary, indent=2) + '\n')
    raise SystemExit(not result.wasSuccessful())
