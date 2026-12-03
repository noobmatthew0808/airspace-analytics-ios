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
assert len(list(out.glob('ac_*.imageset')))==13
for icon in (root/'reference/ui-icons').glob('*.svg'):
    d=out/('ui_'+icon.stem+'.imageset')
    d.mkdir(exist_ok=True)
    shutil.copyfile(icon,d/'icon.svg')
    (d/'Contents.json').write_text(json.dumps({'images':[{'filename':'icon.svg','idiom':'universal'}],'info':{'author':'xcode','version':1},'properties':{'preserves-vector-representation':True,'template-rendering-intent':'template'}}))

# Render the original launcher icon (opaque iOS artwork; system supplies rounded mask).
import subprocess
icon_dir=out/'AppIcon.appiconset'
icon_dir.mkdir(exist_ok=True)
subprocess.run(['rsvg-convert','--width','1024','--height','1024','--background-color','#0F1A2B','--output',str(icon_dir/'AppIcon.png'),str(root/'reference/sky-app/docs/icon.svg')],check=True)
(icon_dir/'Contents.json').write_text(json.dumps({'images':[{'filename':'AppIcon.png','idiom':'universal','platform':'ios','size':'1024x1024'}],'info':{'author':'xcode','version':1}}))
