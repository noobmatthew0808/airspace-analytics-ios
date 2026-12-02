import hashlib,json,pathlib,sys
root=pathlib.Path(__file__).resolve().parents[1]
baseline=json.loads((root/'reference/baselines.json').read_text())[0]
src=root/'reference/sky-app'
expected={f['path']:f for f in baseline['files']}
actual={str(p.relative_to(src)) for p in src.rglob('*') if p.is_file()}
errors=[]
if actual!=set(expected): errors.append(f'missing={sorted(set(expected)-actual)} extra={sorted(actual-set(expected))}')
for path in sorted(actual & set(expected)):
    f=src/path
    b=f.read_bytes()
    sha=hashlib.sha1(b'blob '+str(len(b)).encode()+b'\0'+b).hexdigest()
    if sha!=expected[path]['sha']: errors.append(path+' hash mismatch')
if errors: sys.exit('\n'.join(errors))
print(f'Verified {len(expected)} upstream tracked files byte-for-byte.')
