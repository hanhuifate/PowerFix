"""Only run on a disposable AVD named pf30. Never grant permissions or access real data."""
from pathlib import Path
import os,subprocess,tempfile,zipfile,secrets,sys
sys.path.insert(0,str(Path(__file__).resolve().parents[2]))
from tunnel_lib import tunnel_libraries
tunnel = '--tunnel' in sys.argv
here=Path(__file__).resolve().parent
root=here.parents[1]
sdk=Path(os.environ['ANDROID_HOME'])
android=sdk/'platforms/android-35/android.jar'
tools=sdk/'build-tools/35.0.1'
adb=[sdk/'platform-tools/adb.exe','-s','emulator-5584']
def run(*args):
    return subprocess.check_output([str(x) for x in args],creationflags=subprocess.CREATE_NO_WINDOW).decode('utf-8','replace')
if run(*adb,'shell','getprop','ro.boot.qemu.avd_name').strip()!='pf30': raise SystemExit('Wrong emulator')
with tempfile.TemporaryDirectory() as d:
    w=Path(d)
    run(tools/'aapt2.exe','compile','--dir',root/'res','-o',w/'r.zip')
    manifest=(here/'AndroidManifest.xml').read_text('utf8')
    if tunnel:
        manifest=manifest.replace('<instrumentation','<uses-permission android:name="android.permission.INTERNET"/><uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"/><instrumentation').replace('powerfix.Smoke','powerfix.CheckTunnel')
    (w/'AndroidManifest.xml').write_text(manifest,'utf8')
    run(tools/'aapt2.exe','link','-I',android,'--manifest',w/'AndroidManifest.xml','--custom-package','com.operit.powerfix','--java',w,'-o',w/'app.apk',w/'r.zip')
    files=[root/'src/com/operit/powerfix'/(x+'.java') for x in ('UpdateRules','UpdateProvider','GithubUpdate','ContactPicker','ContactPrompt','PowerFixUi')]
    files += [root/'phone-mcp/src/com/operit/phonemcp'/(x+'.java') for x in ('WindowOcr','NamedTunnel','JdControls','TaobaoControls','BridgeScreen','BridgeRules','PhoneMcp','McpContract')]
    with zipfile.ZipFile(root/'third_party/tesseract4android-4.9.0.aar') as aar:
        tess=w/'tess.jar'
        tess.write_bytes(aar.read('classes.jar'))
        with zipfile.ZipFile(w/'app.apk','a') as z:
            for filename in aar.namelist():
                if filename.startswith('jni/x86_64/') and filename.endswith('.so'):
                    z.writestr('lib/'+filename[4:],aar.read(filename),compress_type=zipfile.ZIP_DEFLATED)
            for language in ('eng','chi_sim'):
                z.write(root/f'third_party/tessdata/{language}.traineddata',f'assets/tessdata/{language}.traineddata')
    run('javac.exe' ,'-encoding','UTF-8','--release','8','-cp',str(android)+';'+str(tess),'-d',w,*here.glob('*.java'),*w.rglob('*.java'),*files)
    run('java.exe','-cp',tools/'lib/d8.jar','com.android.tools.r8.D8','--min-api','24','--lib',android,'--output',w,tess,*w.rglob('*.class'))
    with zipfile.ZipFile(w/'app.apk','a') as z:
        z.write(w/'classes.dex','classes.dex')
        z.write(root/'phone-mcp/assets/phone-tools.json','assets/phone-tools.json')
    if tunnel:
        with zipfile.ZipFile(w/'app.apk','a') as z:
            name,content=tunnel_libraries(root/'third_party')[1]
            z.writestr('lib/'+name,content,compress_type=zipfile.ZIP_DEFLATED)
    os.environ['FIXTURE_PASS']=secrets.token_hex(24)
    run('keytool.exe','-genkeypair','-keystore',w/'tmp.p12','-storepass:env','FIXTURE_PASS','-keyalg','RSA','-alias','fixture','-validity','1','-dname','CN=Fixture')
    def sign(apk, key):
        run('java.exe','-jar',tools/'lib/apksigner.jar','sign','--ks',key,'--ks-pass','env:FIXTURE_PASS',apk)
    if not tunnel:
        upgrade=manifest.replace('versionName="1.0"', 'versionName="1.1"').replace('versionCode="1"', 'versionCode="2"')
        (w/'AndroidManifest.xml').write_text(upgrade,'utf8')
        run('keytool.exe','-genkeypair','-keystore',w/'other.p12','-storepass:env','FIXTURE_PASS','-keyalg','RSA','-alias','fixture','-validity','1','-dname','CN=Other')
        for key in ('tmp','other'):
            apk=w/(key+'.apk')
            run(tools/'aapt2.exe','link','-I',android,'--manifest',w/'AndroidManifest.xml','-o',apk,w/'r.zip')
            sign(apk,w/(key+'.p12'))
            with zipfile.ZipFile(w/'app.apk','a') as z:
                z.write(apk,'assets/'+apk.name)
    sign(w/'app.apk',w/'tmp.p12')
    print(run(*adb,'install',w/'app.apk'))
    try:
        result=run(*adb,'shell','am','instrument','-w','com.operit.fixture/com.operit.powerfix.'+('CheckTunnel' if tunnel else 'Smoke'))
        print(result)
        if 'OK: ' not in result:raise SystemExit(1)
    finally:
        print(run(*adb,'uninstall','com.operit.fixture'))
