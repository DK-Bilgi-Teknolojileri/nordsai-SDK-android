#!/usr/bin/env python3
"""Build/verify a signed Central bundle; uploads are USER_MANAGED, never auto-published.

No private key or Portal token is written to the repository, bundle, or report.
GnuPG verification uses a temporary, isolated public-only keyring and pinned fingerprint.
"""
import argparse
import base64
import datetime as dt
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import uuid
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ARTIFACT = 'nordsai-android'
PORTAL = 'https://central.sonatype.com/api/v1/publisher/'
CONFIG_ENV = {
    'license_name': 'NORDS_POM_LICENSE_NAME',
    'license_url': 'NORDS_POM_LICENSE_URL',
    'developer_name': 'NORDS_POM_DEVELOPER_NAME',
    'developer_email': 'NORDS_POM_DEVELOPER_EMAIL',
}
NS = {'m': 'http://maven.apache.org/POM/4.0.0'}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def fingerprint(value):
    value = value.replace(' ', '').upper()
    require(bool(re.fullmatch(r'[0-9A-F]{40}|[0-9A-F]{64}', value)), 'Use the complete primary-key fingerprint')
    return value


def version():
    source = (ROOT / 'sdk/src/main/java/ai/nords/sdk/NordsClient.kt').read_text()
    return re.search(r'const val SDK_VERSION = "([^"]+)"', source)[1]


def load_environment(config):
    env = os.environ.copy()
    if config.is_file():
        values = json.loads(config.read_text())
        require(set(values) == set(CONFIG_ENV), 'Publication metadata must contain exactly the four documented fields')
        for key, target in CONFIG_ENV.items():
            env.setdefault(target, values[key])
    return env


def publication_metadata(pom):
    require(b'<!DOCTYPE' not in pom, 'Unexpected XML document type')
    doc = ET.fromstring(pom)
    def value(path):
        return doc.findtext(path, '', NS).strip()
    result = {k: value('m:' + k) for k in ('groupId', 'artifactId', 'version', 'name', 'description', 'url', 'packaging')}
    result.update({
        'license_name': value('m:licenses/m:license/m:name'),
        'license_url': value('m:licenses/m:license/m:url'),
        'developer_name': value('m:developers/m:developer/m:name'),
        'developer_email': value('m:developers/m:developer/m:email'),
        'scm_url': value('m:scm/m:url'),
        'scm_connection': value('m:scm/m:connection'),
    })
    require(all(result.values()), 'Missing required POM metadata')
    require(result['artifactId'] == ARTIFACT and result['packaging'] == 'aar', 'Unexpected artifact or packaging')
    require(re.fullmatch(r'[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)+', result['groupId']), 'Invalid groupId')
    require(re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]*', result['version']), 'Invalid version')
    require(not result['version'].endswith('-SNAPSHOT'), 'Snapshot releases are not supported')
    return result


def live_metadata(metadata):
    text = json.dumps(metadata).lower()
    require(not any(word in text for word in ('replace_with', 'test only', 'test-only', '.invalid', '.example', 'localhost')),
            'Test/placeholder publication metadata cannot be uploaded')
    require('@' in metadata['developer_email'], 'A publisher contact email is required')
    for name in ('url', 'license_url', 'scm_url'):
        parsed = urllib.parse.urlsplit(metadata[name])
        require(parsed.scheme == 'https' and parsed.hostname and not parsed.username and not parsed.password,
                'Publication URLs must be valid HTTPS URLs')


def verify_repository(directory, public_key, expected_fingerprint):
    """Validate one GAV directory and every payload/signature/checksum before upload."""
    expected_fingerprint = fingerprint(expected_fingerprint)
    key_text = public_key.read_text()
    require(key_text.lstrip().startswith('-----BEGIN PGP PUBLIC KEY BLOCK-----') and 'PRIVATE KEY' not in key_text,
            'Verification requires an ASCII-armored public-only key')
    poms = list(directory.glob('*.pom'))
    require(len(poms) == 1, 'Expected exactly one publication POM')
    metadata = publication_metadata(poms[0].read_bytes())
    stem = f"{ARTIFACT}-{metadata['version']}"
    payloads = [f'{stem}{suffix}' for suffix in ('.aar', '.pom', '.module', '-sources.jar', '-javadoc.jar')]
    expected_files = set(payloads)
    for name in payloads:
        expected_files.add(name + '.asc')
        expected_files.update(name + '.' + algo for algo in ('md5', 'sha1', 'sha256', 'sha512'))
    require(all(p.is_file() and not p.is_symlink() for p in directory.iterdir()), 'Unexpected directory or symbolic link')
    require({p.name for p in directory.iterdir()} == expected_files, 'Missing or unexpected publication files')
    primary_keys = []
    signers = []
    with tempfile.TemporaryDirectory(prefix='nords-central-public-') as home:
        os.chmod(home, 0o700)
        base = ['gpg', '--no-options', '--homedir', home, '--batch', '--no-auto-key-retrieve']
        imported = subprocess.run(base + ['--import', str(public_key.resolve())], capture_output=True)
        require(imported.returncode == 0, 'Cannot import the verification public key')
        listed = subprocess.run(base + ['--with-colons', '--list-keys'], check=True, capture_output=True, text=True)
        primary = False
        for line in listed.stdout.splitlines():
            fields = line.split(':')
            if fields[0] == 'pub':
                primary = True
                require(fields[1] not in ('r', 'e', 'd'), 'Revoked, expired or disabled public key')
                require(not fields[6] or int(fields[6]) > dt.datetime.now(dt.timezone.utc).timestamp(), 'Expired public key')
            elif fields[0] == 'fpr' and primary:
                primary_keys.append(fields[9].upper())
                primary = False
            elif fields[0] == 'sub':
                primary = False
        require(primary_keys == [expected_fingerprint], 'Public key does not match the pinned primary fingerprint')
        for name in payloads:
            payload = directory / name
            require(payload.stat().st_size > 0, 'Empty publication artifact')
            for algo in ('md5', 'sha1', 'sha256', 'sha512'):
                actual = hashlib.new(algo, payload.read_bytes()).hexdigest()
                require(payload.with_name(name + '.' + algo).read_text().strip().lower() == actual,
                        f'Checksum mismatch: {name}.{algo}')
            result = subprocess.run(base + ['--status-fd=1', '--verify', str(payload) + '.asc', str(payload)],
                                    capture_output=True, text=True)
            valid = [line.split()[2:] for line in result.stdout.splitlines() if line.startswith('[GNUPG:] VALIDSIG ')]
            bad = ('EXPKEYSIG', 'REVKEYSIG', 'EXPSIG', 'BADSIG', 'ERRSIG')
            require(result.returncode == 0 and len(valid) == 1 and not any(x in result.stdout for x in bad),
                    f'PGP signature verification failed: {name}')
            owner = valid[0][9] if len(valid[0]) > 9 else valid[0][0]
            require(owner.upper() == expected_fingerprint, 'Signature is not from the pinned publisher')
            signers.append(valid[0][0])
    for name in (f'{stem}.aar', f'{stem}-sources.jar', f'{stem}-javadoc.jar'):
        with zipfile.ZipFile(directory / name) as archive:
            require(archive.testzip() is None and bool(archive.namelist()), 'Empty or corrupt artifact archive')
            require(not any(p.lower().endswith(('.jks', '.keystore', '.gpg', '.pgp', '.asc')) for p in archive.namelist()),
                    'Unexpected key/signature file embedded in artifact')
            if name.endswith('-sources.jar'):
                require(any(p.endswith('.kt') for p in archive.namelist()), 'Missing Kotlin sources')
            if name.endswith('-javadoc.jar'):
                require('README.md' in archive.namelist() and 'docs/events.md' in archive.namelist(), 'Missing customer documentation')
    module = json.loads((directory / f'{stem}.module').read_text())
    require(module['component']['group'] == metadata['groupId'] and module['component']['module'] == ARTIFACT
            and module['component']['version'] == metadata['version'], 'Gradle metadata/POM mismatch')
    return {'metadata': metadata, 'primary_fingerprint': expected_fingerprint, 'signer_fingerprints': sorted(set(signers)),
            'artifacts_verified': len(payloads), 'checksums_verified': len(payloads) * 4,
            'relative_directory': metadata['groupId'].replace('.', '/') + f"/{ARTIFACT}/{metadata['version']}"}


def verify_bundle(bundle, public_key, expected_fingerprint):
    with tempfile.TemporaryDirectory(prefix='nords-central-bundle-') as temp:
        destination = Path(temp)
        with zipfile.ZipFile(bundle) as archive:
            names = archive.namelist()
            require(len(names) == len(set(names)) and len(names) <= 100, 'Duplicate or excessive bundle entries')
            require(sum(item.file_size for item in archive.infolist()) <= 100 * 1024 * 1024, 'Bundle exceeds verification size limit')
            for name in names:
                path = Path(name)
                require(not path.is_absolute() and '..' not in path.parts and '\\' not in name and not name.endswith('/'), 'Invalid bundle path')
                target = destination / path
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(archive.read(name))
        poms = list(destination.rglob('*.pom'))
        require(len(poms) == 1, 'Expected one GAV per deployment bundle')
        report = verify_repository(poms[0].parent, public_key, expected_fingerprint)
        expected = {report['relative_directory'] + '/' + p.name for p in poms[0].parent.iterdir()}
        require(set(names) == expected, 'Bundle path does not match POM coordinates')
        report['bundle_sha256'] = hashlib.sha256(bundle.read_bytes()).hexdigest()
        return report


def build(args):
    require(shutil.which('gpg'), 'Install GnuPG before building a signed bundle')
    env = load_environment(args.config)
    if args.test_only:
        env.update({
            'NORDS_POM_LICENSE_NAME': 'TEST ONLY - not a distribution license',
            'NORDS_POM_LICENSE_URL': 'https://publishing.invalid/test-only',
            'NORDS_POM_DEVELOPER_NAME': 'TEST ONLY',
            'NORDS_POM_DEVELOPER_EMAIL': 'test@publishing.invalid',
        })
    else:
        live_metadata(dict(url='https://github.com/DK-Bilgi-Teknolojileri/nordsai-SDK-android',
                           scm_url='https://github.com/DK-Bilgi-Teknolojileri/nordsai-SDK-android',
                           **{k: env.get(v, '') for k, v in CONFIG_ENV.items()}))
    for name in (*CONFIG_ENV.values(), 'NORDS_SIGNING_KEY', 'NORDS_SIGNING_PASSWORD'):
        require(bool(env.get(name)), f'Required environment variable: {name}')
    require(re.fullmatch(r'[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)+', args.group_id), 'Invalid group ID')
    staging = ROOT / 'build/central-staging'
    if staging.exists():
        shutil.rmtree(staging)
    subprocess.run([str(ROOT / 'gradlew'), '--no-daemon', '--no-configuration-cache', '--console=plain',
                    '-PnordsCentralRelease=true', f'-PnordsMavenGroup={args.group_id}',
                    ':sdk:publishReleasePublicationToCentralStagingRepository'], cwd=ROOT, env=env, check=True)
    directory = staging / args.group_id.replace('.', '/') / ARTIFACT / version()
    # Maven index files are not part of a Central deployment bundle.
    for path in directory.glob('*'):
        # Gradle also emits checksums of signatures; Central neither needs nor signs those.
        if any(path.name.endswith('.asc.' + algo) for algo in ('md5', 'sha1', 'sha256', 'sha512')):
            path.unlink()
            continue
        if path.suffix in ('.aar', '.pom', '.module', '.jar'):
            for algo in ('md5', 'sha1', 'sha256', 'sha512'):
                path.with_name(path.name + '.' + algo).write_text(hashlib.new(algo, path.read_bytes()).hexdigest())
    report = verify_repository(directory, args.public_key, args.fingerprint)
    output = ROOT / 'output' / ('central-test-only' if args.test_only else 'central')
    output.mkdir(parents=True, exist_ok=True)
    bundle = output / f'{ARTIFACT}-{version()}-central.zip'
    with zipfile.ZipFile(bundle, 'w', zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(directory.iterdir()):
            archive.write(path, report['relative_directory'] + '/' + path.name)
    report = verify_bundle(bundle, args.public_key, args.fingerprint)
    report.update({'test_only': args.test_only, 'uploaded': False, 'published': False,
                   'bundle': str(bundle.relative_to(ROOT)), 'verified_at_utc': dt.datetime.now(dt.timezone.utc).isoformat()})
    (output / 'verification.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report, indent=2))


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise ValueError('Central redirects are not followed with publisher credentials')


def portal_request(path, data, content_type):
    username = os.environ.get('NORDS_CENTRAL_USERNAME', '')
    password = os.environ.get('NORDS_CENTRAL_PASSWORD', '')
    require(username and password, 'Central Portal user-token credentials are required in the environment')
    token = base64.b64encode(f'{username}:{password}'.encode()).decode()
    request = urllib.request.Request(PORTAL + path, data=data, method='POST',
                                     headers={'Authorization': 'Bearer ' + token, 'Content-Type': content_type})
    try:
        with urllib.request.build_opener(NoRedirect).open(request, timeout=60) as response:
            return response.read(1024 * 1024)
    except urllib.error.HTTPError as error:
        raise ValueError(f'Central returned HTTP {error.code}; inspect the deployment in the Portal') from None


def upload(args):
    report = verify_bundle(args.bundle, args.public_key, args.fingerprint)
    live_metadata(report['metadata'])
    boundary = 'nords-' + uuid.uuid4().hex
    data = (f'--{boundary}\r\nContent-Disposition: form-data; name="bundle"; filename="central-bundle.zip"\r\n'
            'Content-Type: application/octet-stream\r\n\r\n').encode() + args.bundle.read_bytes() + f'\r\n--{boundary}--\r\n'.encode()
    name = urllib.parse.quote(f"{ARTIFACT}-{report['metadata']['version']}")
    deployment = portal_request(f'upload?publishingType=USER_MANAGED&name={name}', data,
                                f'multipart/form-data; boundary={boundary}').decode().strip()
    deployment = str(uuid.UUID(deployment))
    result = {'deployment_id': deployment, 'publishing_type': 'USER_MANAGED', 'published': False,
              'bundle_sha256': report['bundle_sha256'], 'portal': 'https://central.sonatype.com/publishing'}
    output = ROOT / 'output/central'
    output.mkdir(parents=True, exist_ok=True)
    (output / 'deployment.json').write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps(result, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    for name in ('build', 'verify', 'upload'):
        command = commands.add_parser(name)
        command.add_argument('--public-key', required=True, type=Path)
        command.add_argument('--fingerprint', required=True)
        if name == 'build':
            command.add_argument('--config', type=Path, default=ROOT / 'publishing/central.json')
            command.add_argument('--group-id', default='ai.nords')
            command.add_argument('--test-only', action='store_true', help='Use unmistakable test metadata; upload rejects this bundle')
        else:
            command.add_argument('--bundle', type=Path, default=ROOT / f'output/central/{ARTIFACT}-{version()}-central.zip')
    status = commands.add_parser('status')
    status.add_argument('--deployment-id', required=True)
    args = parser.parse_args()
    try:
        if args.command == 'build': build(args)
        elif args.command == 'verify': print(json.dumps(verify_bundle(args.bundle, args.public_key, args.fingerprint), indent=2))
        elif args.command == 'upload': upload(args)
        else:
            deployment = str(uuid.UUID(args.deployment_id))
            response = json.loads(portal_request('status?id=' + deployment, b'', 'application/json'))
            print(json.dumps({'deployment_id': deployment, 'state': response.get('deploymentState'), 'errors': response.get('errors', {})}, indent=2))
    except (ValueError, OSError, subprocess.CalledProcessError, zipfile.BadZipFile, ET.ParseError, KeyError) as error:
        parser.exit(1, f'Central release failed: {error}\n')


if __name__ == '__main__':
    main()
