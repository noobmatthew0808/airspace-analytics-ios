import pathlib,json,shutil
root=pathlib.Path(__file__).resolve().parents[1]
out=root/'GeneratedAssets.xcassets'
out.mkdir(exist_ok=True)
(out/'Contents.json').write_text(json.dumps({'info':{'author':'xcode','version':1}}))
for icon in (root/'reference/sky-app/tools/icons/svg').glob('*.svg'):
    d=out/('ac_'+icon.stem+'.imageset')
    d.mkdir(exist_ok=True)
    shutil.copyfile(icon,d/'icon.svg')
    (d/'Contents.json').write_text(json.dumps({'images':[{'filename':'icon.svg','idiom':'universal'}],'info':{'author':'xcode','version':1},'properties':{'preserves-vector-representation':True}}))
assert len(list(out.glob('*.imageset')))==13
