"""Combine real release files into a manifest. Missing platforms are never invented."""
from pathlib import Path
from urllib.parse import quote, urlparse
import argparse
import hashlib
import json
import re

root = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--base-url', required=True, help='Public HTTPS directory containing the release files')
parser.add_argument('--windows-x64', type=Path)
parser.add_argument('--windows-arm64', type=Path)
parser.add_argument('--linux-x64', type=Path)
parser.add_argument('--linux-arm64', type=Path)
parser.add_argument('--macos-x64', type=Path)
parser.add_argument('--macos-arm64', type=Path)
parser.add_argument('--output', type=Path, default=root/'dist/update-manifest.json')
parser.add_argument('--notes', default=None,
                    help='Resumen opcional. Si se omite, se toma la entrada de VERSION en CHANGELOG.md.')
parser.add_argument('--channel', choices=('NIGHTLY', 'BETA', 'STABLE'), default='STABLE',
                    help='Canal explícito del manifiesto; no cambia la verificación de hashes')
args = parser.parse_args()
url = urlparse(args.base_url)
if url.scheme != 'https' or not url.hostname or url.username or url.password:
    parser.error('--base-url must be a public HTTPS directory without credentials')
platforms = {}
for key in ('windows-x64','windows-arm64','linux-x64','linux-arm64','macos-x64','macos-arm64'):
    file = getattr(args, key.replace('-', '_'))
    if file is None: continue
    if not file.is_file(): parser.error(f'File does not exist: {file}')
    digest = hashlib.sha256()
    with file.open('rb') as payload:
        for block in iter(lambda: payload.read(1024 * 1024), b''):
            digest.update(block)
    platforms[key] = {'downloadUrl': args.base_url.rstrip('/') + '/' + quote(file.name),
                      'sha256': digest.hexdigest(), 'sizeBytes': file.stat().st_size}
if not platforms: parser.error('Supply at least one real platform package')
version = (root/'VERSION').read_text().strip()

def release_notes() -> str:
    if args.notes is not None:
        return args.notes.strip()
    changelog = root / 'CHANGELOG.md'
    if changelog.is_file():
        text = changelog.read_text(encoding='utf-8')
        pattern = rf'(?ms)^##[ \t]+{re.escape(version)}(?:[ \t]+—[^\r\n]*)?\r?\n(?P<body>.*?)(?=^##[ \t]|\Z)'
        match = re.search(pattern, text)
        if match:
            bullets = [line.strip() for line in re.findall(r'(?m)^\s*-\s+(.+?)\s*$', match.group('body'))]
            if bullets:
                summary = ' '.join(bullets[:4])
                summary = summary.replace('**', '').replace('`', '')
                if len(summary) > 720:
                    summary = summary[:717].rstrip() + '…'
                return f'AdisDB {version}: {summary}'
    return f'AdisDB {version}: actualización disponible. Consulta el historial de cambios para ver las novedades verificadas.'

manifest = {'version': version, 'channel': args.channel}
# Keep root Windows fields for installed clients older than 0.11.
if 'windows-x64' in platforms: manifest.update(platforms['windows-x64'])
manifest.update(notes=release_notes(), platforms=platforms)
args.output.parent.mkdir(parents=True, exist_ok=True)
args.output.write_text(json.dumps(manifest, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
print(args.output)
