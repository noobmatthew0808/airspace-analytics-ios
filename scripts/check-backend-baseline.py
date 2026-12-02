import json,pathlib,subprocess,sys
root=pathlib.Path(__file__).resolve().parents[1]
spec=json.loads((root/'reference/baselines.json').read_text())[1]
directory=sys.argv[1]
head=subprocess.check_output(['git','-C',directory,'rev-parse','HEAD'],text=True).strip()
assert head==spec['commit'], (head,spec['commit'])
raw=subprocess.check_output(['git','-C',directory,'ls-tree','-r','-z','HEAD'])
actual={}
for line in raw.split(b'\0'):
    if not line:continue
    meta,path=line.split(b'\t',1)
    mode,kind,sha=meta.decode().split()
    if kind=='blob':actual[path.decode()]={'sha':sha,'mode':mode}
expected={x['path']:{'sha':x['sha'],'mode':x['mode']} for x in spec['files']}
assert actual==expected, 'Original backend tree differs from locked inventory'
print(f'Verified {len(expected)} backend tracked files and modes at {head}')
