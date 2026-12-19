"""Export exactly the images referenced by the delivery Compose files and build a ZIP."""
import argparse
import gzip
import hashlib
import json
import re
import shutil
import subprocess
import tarfile
from pathlib import Path
from zipfile import ZIP_STORED, ZipFile


def main():
    source = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser()
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    output = args.output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    images = sorted({image for name in ('compose.yml', 'compose.learning.yml')
                     for image in re.findall(r'^\s*image:\s*([^\s#]+)', (source / name).read_text(encoding='utf-8'), re.M)})
    if len(images) != 10:
        raise RuntimeError(f'Unexpected image count: {len(images)}')
    platforms = subprocess.check_output(['docker', 'image', 'inspect', '--format', '{{.Os}}/{{.Architecture}}', *images], text=True).splitlines()
    if platforms != ['linux/amd64'] * len(images):
        raise RuntimeError('Every delivery image must be Linux amd64')
    image_archive = output.with_suffix('.images.tar.gz.part')
    partial = output.with_suffix('.zip.part')
    with subprocess.Popen(['docker', 'image', 'save', '--platform', 'linux/amd64', *images], stdout=subprocess.PIPE) as process:
        with gzip.open(image_archive, 'wb', compresslevel=3) as stream:
            shutil.copyfileobj(process.stdout, stream, length=1024 * 1024)
        if process.wait():
            raise RuntimeError('docker image save failed')
    with image_archive.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    with tarfile.open(image_archive, 'r|gz') as archive:
        for member in archive:
            if member.name == 'manifest.json':
                tags = [tag for row in json.load(archive.extractfile(member)) for tag in row.get('RepoTags', [])]
                if sorted(tags) != images:
                    raise RuntimeError('Exported image manifest does not match Compose')
                break
        else:
            raise RuntimeError('Docker image manifest missing')
    files = {
        'start.cmd': '启动.cmd', 'stop.cmd': '停止.cmd', 'start.ps1': 'start.ps1',
        'compose.yml': 'compose.yml', 'compose.learning.yml': 'compose.learning.yml',
        'nginx.conf': 'nginx.conf', 'smtp.env.example': 'smtp.env.example',
        'ai.env.example': 'ai.env.example', '使用说明.md': '使用说明.md', '验收记录.md': '验收记录.md',
    }
    root = output.stem
    with ZipFile(partial, 'w', ZIP_STORED) as package:
        for filename, target in files.items():
            package.write(source / filename, f'{root}/{target}')
        package.write(image_archive, f'{root}/images.tar.gz')
        package.writestr(f'{root}/images.sha256', digest + '\n')
    with ZipFile(partial) as package:
        if package.testzip() is not None or len(package.namelist()) != len(files) + 2:
            raise RuntimeError('ZIP validation failed')
    partial.replace(output)
    image_archive.unlink()
    print(f'{output}: {output.stat().st_size:,} bytes, {len(images)} images')


if __name__ == '__main__':
    main()
