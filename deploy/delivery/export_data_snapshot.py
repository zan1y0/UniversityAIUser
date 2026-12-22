"""Create a portable, read-only snapshot of the local development MySQL data."""
import argparse
import base64
import gzip
import hashlib
import hmac
import json
import os
import shutil
import subprocess
import tarfile
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath

from cryptography.hazmat.primitives.ciphers.aead import AESGCM


ROOT = Path(__file__).resolve().parents[2]
MYSQL_BIN = Path(r'C:\Program Files\MySQL\MySQL Server 8.0\bin')
# Keep table schemas and business history; remove operational authentication,
# unfinished-upload and search replay data from a portable snapshot.
EMPTY_TABLES = (
    'auth_tokens', 'auth_refresh_history', 'email_challenges', 'email_send_quota',
    'account_invitations', 'idempotency_records', 'upload_sessions',
    'event_outbox', 'program_search_outbox', 'global_search_outbox',
)
FIELDS = {
    'message_chat_records': ('content',),
    'message_friend_requests': ('greeting',),
    'message_teaching_notices': ('title', 'content'),
}
COUNT_TABLES = ('app_users', 'programs', 'questions', 'attempts', 'practice_sessions',
                'wrong_items', 'plans', 'conversations', 'teaching_tasks', 'files', 'flyway_schema_history')


def sha256(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def hkdf(material, salt):
    prk = hmac.digest(salt, material, 'sha256')
    return hmac.digest(prk, b'db-field\x01', 'sha256')


def field_key():
    configured = os.environ.get('APP_CRYPTO_DB_KEY', '').strip()
    if configured:
        try:
            decoded = base64.b64decode(configured, validate=True)
            material = decoded if len(decoded) >= 16 else configured.encode()
        except ValueError:
            material = configured.encode()
        return hkdf(material, b'kaoyan-db-field')
    return hkdf(b'kaoyan-ai-local-development-field-key', b'kaoyan-db-field-dev')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    props = dict(line.split('=', 1) for line in (ROOT / 'backend/.local-data/mysql-local.properties')
                 .read_text(encoding='utf-8-sig').splitlines() if line and not line.lstrip().startswith('#') and '=' in line)
    db = props['MYSQL_DB']
    if db != 'kaoyan_ai':
        raise RuntimeError('Unexpected source database')
    env = os.environ.copy()
    env['MYSQL_PWD'] = props['MYSQL_PASSWORD']
    options = ['--host', props['MYSQL_HOST'], '--port', props['MYSQL_PORT'], '--user', props['MYSQL_USER'],
               '--default-character-set=utf8mb4']

    def query(sql):
        result = subprocess.run([str(MYSQL_BIN / 'mysql.exe'), *options, db, '-N', '-B', '-e', sql],
                                env=env, check=True, capture_output=True, encoding='utf-8')
        return [row.split('\t') for row in result.stdout.splitlines()]

    counts = {name: int(count) for name, count in query(' UNION ALL '.join(
        f"SELECT '{table}',COUNT(*) FROM `{table}`" for table in COUNT_TABLES))}
    if not counts['app_users'] or not counts['programs']:
        raise RuntimeError('Source database contains no business data')
    active_jobs = query("SELECT COUNT(*) FROM jobs WHERE JSON_UNQUOTE(JSON_EXTRACT(payload,'$.status')) IN ('queued','running')")
    if int(active_jobs[0][0]):
        raise RuntimeError('Wait for original queued/running jobs to finish before collecting a snapshot')
    # Existing development ciphertext is decrypted for portability. The backend
    # accepts legacy plaintext and will encrypt new writes with its own local key.
    cipher = AESGCM(field_key())
    updates = []
    for table, columns in FIELDS.items():
        for column in columns:
            for row_id, encrypted in query(f"SELECT HEX(CAST(id AS CHAR)),HEX(`{column}`) FROM `{table}` WHERE `{column}` LIKE 'v1:%'"):
                value = bytes.fromhex(encrypted).decode('utf-8')
                payload = base64.b64decode(value[3:], validate=True)
                decoded = cipher.decrypt(payload[:12], payload[12:], b'kaoyan-db-field:v1')
                updates.append(f"UPDATE `{table}` SET `{column}`=CONVERT(0x{decoded.hex()} USING utf8mb4) WHERE id=CONVERT(0x{row_id} USING utf8mb4);\n")

    dump = output / 'mysql.sql.gz'
    dump_part = output / 'mysql.sql.gz.part'
    common = [str(MYSQL_BIN / 'mysqldump.exe'), *options, '--single-transaction', '--skip-lock-tables',
              '--skip-add-locks', '--skip-column-statistics', '--set-gtid-purged=OFF', '--no-tablespaces', '--hex-blob']
    with gzip.open(dump_part, 'wb', compresslevel=6) as stream:
        stream.write(b'USE `kaoyan_ai`;\n')
        for command in ([*common, '--no-data', db, *EMPTY_TABLES],
                        [*common, *(f'--ignore-table={db}.{table}' for table in EMPTY_TABLES), db]):
            with subprocess.Popen(command, env=env, stdout=subprocess.PIPE) as process:
                shutil.copyfileobj(process.stdout, stream, 1024 * 1024)
                if process.wait():
                    raise RuntimeError('mysqldump failed')
        stream.write(b'\nSET NAMES utf8mb4;\n')
        stream.write(b'UPDATE program_search_sync_state SET maintenance=0 WHERE id=1;\n')
        stream.write(b'UPDATE global_search_state SET maintenance=0 WHERE id=1;\n')
        for statement in updates:
            stream.write(statement.encode('utf-8'))
    dump_part.replace(dump)

    rows = query("SELECT id FROM files UNION SELECT storage_key FROM teaching_submission_attachments WHERE storage_key IS NOT NULL UNION SELECT storage_key FROM teaching_task_attachments WHERE storage_key IS NOT NULL")
    roots = (ROOT / 'backend/.local-data/private-files', ROOT / '.local-data/private-files')
    missing = []
    copied = []
    attachments = output / 'private-files.tar.gz'
    with tarfile.open(attachments, 'w:gz') as archive:
        for (key,) in rows:
            relative = PurePosixPath(key)
            if relative.is_absolute() or '..' in relative.parts or '\\' in key:
                raise RuntimeError('Invalid stored attachment key')
            found = next((root / key for root in roots if (root / key).is_file()), None)
            if found is None:
                missing.append(key)
                continue
            archive.add(found, arcname=key, recursive=False)
            copied.append(key)

    metadata = {
        'snapshotAt': datetime.now(timezone.utc).isoformat(),
        'counts': counts,
        'excludedOperationalTables': list(EMPTY_TABLES),
        'convertedHistoricalEncryptedFields': len(updates),
        'attachmentCount': len(copied),
        'missingAttachmentKeys': missing,
        'sha256': {dump.name: sha256(dump), attachments.name: sha256(attachments)},
    }
    (output / 'snapshot.json').write_text(json.dumps(metadata, ensure_ascii=False, indent=2), encoding='utf-8')
    print(f'Snapshot created: {counts}; attachments present={len(copied)}, missing={len(missing)}; decrypted historical fields={len(updates)}')


if __name__ == '__main__':
    main()
