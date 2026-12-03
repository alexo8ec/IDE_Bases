"""Verify the real AdisDB distributables and write the public release inventory."""
from pathlib import Path
from urllib.parse import quote, unquote, urlparse
import argparse, hashlib, io, json, zipfile

root=Path(__file__).resolve().parent.parent
dist=root/'dist'
version=(root/'VERSION').read_text().strip()
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--base-url',default='https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist')
args=parser.parse_args()
base=args.base_url.rstrip('/')
if urlparse(base).scheme!='https':raise ValueError('HTTPS required')
def sha(path):
    digest=hashlib.sha256()
    with path.open('rb') as stream:
        while block:=stream.read(1024*1024):digest.update(block)
    return digest.hexdigest()
manifest=json.loads((dist/'update-manifest.json').read_text(encoding='utf-8-sig'))
assert manifest['version']==version and len(manifest['platforms'])==5
installer=dist/'installer'/f'AdisDB-{version}.exe'
portable=dist/f'AdisDB-{version}-win64.zip'
files=[installer]
for platform,entry in manifest['platforms'].items():
    name=Path(unquote(urlparse(entry['downloadUrl']).path)).name
    assert name.startswith(f'AdisDB-{version}-')
    path=dist/name
    assert path.is_file() and sha(path)==entry['sha256'],platform
    files.append(path)
assert manifest['sha256']==manifest['platforms']['windows-x64']['sha256']
with zipfile.ZipFile(portable) as archive:
    entries = {name.replace('\\', '/'): name for name in archive.namelist()}
    assert archive.read(entries['AdisDB.exe'])==archive.read(entries['NexoDB Studio.exe'])
    assert archive.read(entries['app/AdisDB.cfg'])==archive.read(entries['app/NexoDB Studio.cfg'])
    with zipfile.ZipFile(io.BytesIO(archive.read(entries['app/nexodb-studio.jar']))) as app:
        assert app.read('com/nexodb/version.txt').decode('utf-8').strip() == version, 'Incorrect embedded application version'
        assert f'Implementation-Version: {version}' in app.read('META-INF/MANIFEST.MF').decode('utf-8').splitlines(), 'Incorrect JAR manifest version'
        assert b'AdisDB' in app.read('com/nexodb/util/ProductBrand.class')
        assert app.read('com/nexodb/licensing/public-key.der')==(root/'resources/com/nexodb/licensing/public-key.der').read_bytes()
        assert not any(name.startswith(('com/nexodb/issuer/','.signing/')) or name.endswith(('.nxvault','.nexolicense')) for name in app.namelist())
def item(path):return {'file':path.name,'url':base+'/'+quote(path.relative_to(dist).as_posix()),'sha256':sha(path)}
release={'product':'AdisDB','suite':'AdisOne','version':version,'publisher':'Alex Mite Salazar','contact':'alexo8ec@hotmail.com','notes':manifest['notes'],'installer':item(installer),'portable':item(portable),'platforms':manifest['platforms']}
release_path = dist/'release-manifest.json'
if release_path.is_file():
    windows_inventory = json.loads(release_path.read_text(encoding='utf-8-sig'))
    if windows_inventory.get('version') == version and 'signing' in windows_inventory:
        assert windows_inventory['installer']['sha256'] == release['installer']['sha256']
        release['signing'] = windows_inventory['signing']
universal=dist/f'AdisDB-{version}-universal.zip'
if universal.is_file():release['universal']=item(universal);files.append(universal)
mobile=json.loads((dist/'android-update-manifest.json').read_text(encoding='utf-8-sig'))
apk=dist/Path(unquote(urlparse(mobile['downloadUrl']).path)).name
assert mobile['version']==(root/'android/VERSION').read_text().strip() and sha(apk)==mobile['sha256']
release['android']=mobile
files.append(apk)
packages_path = dist/'platform-packages.json'
packages = json.loads(packages_path.read_text(encoding='utf-8-sig'))
for package in packages:
    entry = manifest['platforms'][package['platform']]
    assert package['sha256'] == entry['sha256'], package['platform']
    package['file'] = Path(unquote(urlparse(entry['downloadUrl']).path)).name
    package['runtime']['archive'] = Path(package['runtime']['archive']).name
packages_path.write_text(json.dumps(packages, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
release_path.write_text(json.dumps(release,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
(dist/'SHA256SUMS.txt').write_text(''.join(f'{sha(path)}  {path.relative_to(dist).as_posix()}\n' for path in files),encoding='ascii')
print(f'AdisDB {version}: {len(files)} real distributables, legacy launcher aliases, public key, version and SHA-256 verified.')
