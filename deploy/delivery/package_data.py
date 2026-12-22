"""Create the private data edition using the already verified application images."""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
from zipfile import ZIP_STORED, ZipFile


def sha256(file):
    with file.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('base', type=Path)
    parser.add_argument('data', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--smtp-env', type=Path,
                        help='Include an explicitly authorized real SMTP configuration')
    args = parser.parse_args()
    source = Path(__file__).resolve().parent
    output = args.output.resolve()
    data = args.data.resolve()
    snapshot = json.loads((data / 'snapshot.json').read_text(encoding='utf-8'))
    for filename in ('mysql.sql.gz', 'private-files.tar.gz'):
        if sha256(data / filename) != snapshot['sha256'][filename]:
            raise RuntimeError(f'Invalid snapshot checksum: {filename}')
    files = {
        'start.cmd': '启动.cmd', 'stop.cmd': '停止.cmd', 'start.ps1': 'start.ps1',
        'compose.yml': 'compose.yml', 'compose.learning.yml': 'compose.learning.yml',
        'compose.data.yml': 'compose.data.yml', 'nginx.conf': 'nginx.conf',
        'smtp.env.example': 'smtp.env.example', 'ai.env.example': 'ai.env.example',
        '使用说明-完整数据版.md': '使用说明.md', '完整数据验收记录.md': '验收记录.md',
    }
    smtp_file = args.smtp_env.resolve() if args.smtp_env else None
    if smtp_file:
        settings = {}
        for line in smtp_file.read_text(encoding='utf-8-sig').splitlines():
            if line.strip() and not line.lstrip().startswith('#') and '=' in line:
                key, value = line.split('=', 1)
                settings[key.strip()] = value.strip().strip("\"'")
        required = ('APP_SMTP_HOST', 'APP_SMTP_PORT', 'APP_SMTP_USERNAME', 'APP_SMTP_PASSWORD', 'APP_MAIL_FROM')
        if (any(not settings.get(key, '').strip() for key in required)
                or settings['APP_SMTP_HOST'] in ('mailpit', 'smtp.example.com')
                or settings['APP_SMTP_PASSWORD'] == 'replace-with-smtp-authorization-code'
                or settings.get('APP_SMTP_AUTH') != 'true'
                or (settings.get('APP_SMTP_SSL') == 'true') == (settings.get('APP_SMTP_STARTTLS') == 'true')):
            raise RuntimeError('Invalid real SMTP configuration')
        if set(settings) - (set(required) | {'APP_SMTP_AUTH', 'APP_SMTP_SSL', 'APP_SMTP_STARTTLS', 'BOOTSTRAP_ADMIN_EMAIL'}):
            raise RuntimeError('SMTP file contains unexpected settings')
    output.parent.mkdir(parents=True, exist_ok=True)
    partial = output.with_suffix('.zip.part')
    root = output.stem
    with ZipFile(args.base) as base, ZipFile(partial, 'w', ZIP_STORED) as package:
        names = {PurePosixPath(name).name: name for name in base.namelist()}
        expected = base.read(names['images.sha256']).decode('ascii').strip()
        digest = hashlib.sha256()
        with base.open(names['images.tar.gz']) as image, package.open(f'{root}/images.tar.gz', 'w', force_zip64=True) as archive:
            for block in iter(lambda: image.read(1024 * 1024), b''):
                digest.update(block)
                archive.write(block)
        if digest.hexdigest() != expected:
            raise RuntimeError('Base image archive checksum mismatch')
        package.writestr(f'{root}/images.sha256', expected + '\n')
        for name, target in files.items():
            package.write(source / name, f'{root}/{target}')
        if smtp_file:
            package.write(smtp_file, f'{root}/.env.smtp')
        for name in ('mysql.sql.gz', 'private-files.tar.gz', 'snapshot.json'):
            package.write(data / name, f'{root}/data/{name}')
    with ZipFile(partial) as package:
        if len(package.namelist()) != 16 + bool(smtp_file) or package.testzip() is not None:
            raise RuntimeError('Data package verification failed')
    partial.replace(output)
    print(f'{output}: {output.stat().st_size:,} bytes; verified data and images')


if __name__ == '__main__':
    main()
