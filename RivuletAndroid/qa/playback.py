"""Test the signed APK with local media and a simulated Plex library on a fresh TV."""
import io
import re
import sys
import time
import threading
import subprocess as sp
from http.server import ThreadingHTTPServer, SimpleHTTPRequestHandler
from pathlib import Path
from tempfile import TemporaryDirectory
from xml.etree import ElementTree
from PIL import Image

def adb(*args):
    return sp.check_output(['adb', *args], timeout=25)

def remote(key):
    adb('shell','input','keyevent','KEYCODE_'+key)
    time.sleep(.42)

def take(name):
    data=adb('exec-out','screencap','-p')
    Path('evidence',name+'.png').write_bytes(data)
    return Image.open(io.BytesIO(data)).convert('RGB')

def play(name, horizontal):
    preview=take(name+'-before')
    remote('DPAD_CENTER')
    for attempt in range(16):
        time.sleep(1)
        capture=take(name)
        w,h=capture.size
        red,green,blue=capture.getpixel((w//2,h//2))
        if (horizontal and red>185 and green<50) or (not horizontal and green>180 and red<50):
            break
        # A touch on the dialog can leave the window in touch mode. Only
        # retry OK if the whole screen is still the exact catalog frame.
        if attempt==2 and capture.tobytes()==preview.tobytes():
            print('Returning from touch input to the remote',flush=True)
            remote('ENTER')
    else:
        raise AssertionError('Expected test video did not start: '+name)
    time.sleep(2)
    capture=take(name)
    assert w>h and abs(w/h-16/9)<.04, (w,h)
    regions=[(.03,.02,.97,.10),(.03,.90,.97,.98)] if horizontal else [(.02,.03,.095,.97),(.905,.03,.98,.97)]
    for x1,y1,x2,y2 in regions:
        area=capture.crop((int(w*x1),int(h*y1),int(w*x2),int(h*y2)))
        high=max(val[1] for val in area.getextrema())
        print(name,area.size,'max channel in bar:',high,flush=True)
        assert high<=5, 'Visible content outside the picture'
    remote('BACK')
    time.sleep(.7)

with TemporaryDirectory() as temp:
    for size, name, color in [('640x270','wide','red'),('480x360','classic','lime')]:
        sp.run(['ffmpeg','-loglevel','error','-f','lavfi','-i','color=c='+color+':size='+size+':rate=24',
                '-t','50','-c:v','libx264','-preset','ultrafast','-pix_fmt','yuv420p','-movflags','+faststart',
                str(Path(temp,name+'.mp4'))],check=True)
    Path(temp,'list.m3u').write_text('#EXTM3U\n#EXTINF:-1,Wide\nwide.mp4\n#EXTINF:-1,Classic\nclassic.mp4\n')
    sections=threading.Event()
    class Fixture(SimpleHTTPRequestHandler):
        def do_GET(self):
            route=self.path.split('?')[0]
            if route.startswith(('/library/','/hubs/')):
                if self.headers.get('X-Plex-Token')!='fixturekey':
                    self.send_error(401)
                    return
                body=b'{"MediaContainer":{}}'
                if route=='/library/sections':
                    body=b'{"MediaContainer":{"Directory":[{"title":"Test Movies","type":"movie","key":"1"}]}}'
                    sections.set()
                self.send_response(200)
                self.send_header('Content-Type','application/json')
                self.send_header('Content-Length',str(len(body)))
                self.end_headers()
                self.wfile.write(body)
                return
            super().do_GET()
    server=ThreadingHTTPServer(('127.0.0.1',8765),
                  lambda *a,**kw: Fixture(*a,directory=temp,**kw))
    threading.Thread(target=server.serve_forever,daemon=True).start()
    adb('shell','am','start','-W','-n',sys.argv[1]+'/org.rivulet.tv.TVActivity')
    time.sleep(3)
    drawer=take('menu')
    assert drawer.getpixel((20,350))==(0,0,0)
    remote('DPAD_DOWN')
    remote('DPAD_DOWN')
    remote('DPAD_CENTER')
    time.sleep(1)
    def controls():
        for _ in range(3):
            output=adb('shell','uiautomator','dump','/sdcard/form.xml')
            if b'dumped to' in output:
                return ElementTree.fromstring(adb('exec-out','cat','/sdcard/form.xml'))
            time.sleep(.5)
        raise RuntimeError(output)
    def tap(node):
        x1,y1,x2,y2=map(int,re.findall(r'\d+',node.attrib['bounds']))
        adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
        time.sleep(.6)
    field=controls().find(".//node[@class='android.widget.EditText']")
    assert field is not None, 'No playlist field'
    if field.get('focused')!='true': tap(field)
    adb('shell','input','text','http://127.0.0.1:8765/list.m3u')
    time.sleep(.5)
    if 'mInputShown=true' in adb('shell','dumpsys','input_method').decode(errors='replace'):
        remote('BACK')
    form=controls()
    take('form')
    confirm=form.find(".//node[@resource-id='android:id/button1']")
    if confirm is None:
        confirm=form.find(".//node[@text='Συνέχεια']")
    assert confirm is not None, ElementTree.tostring(form,encoding="unicode")
    tap(confirm)
    time.sleep(4)
    # UP keeps the initial hero selected and returns focus to the D-pad.
    remote('DPAD_UP')
    take('catalog')
    play('wide',True)
    remote('DPAD_DOWN')
    remote('DPAD_RIGHT')
    take('focus')
    play('classic',False)
    take('back')
    print('Playback checks passed')

    # With one live playlist the menu starts at Live TV, then Plex PIN,
    # then the address form. No real account or Plex service is involved.
    remote('BACK')
    remote('DPAD_DOWN')
    remote('DPAD_DOWN')
    remote('DPAD_CENTER')
    time.sleep(1)
    def fields():
        result=controls().findall(".//node[@class='android.widget.EditText']")
        assert len(result)==2, 'Expected Plex address and token fields'
        return result
    address='http://127.0.0.1:8765/'
    first=fields()[0]
    if first.get('focused')!='true': tap(first)
    adb('shell','input','text',address)
    time.sleep(.6)
    remote('TAB')
    first,second=fields()
    if second.get('focused')!='true': tap(second)
    assert fields()[1].get('focused')=='true', 'No token field focus'
    adb('shell','input','text','fixturekey')
    time.sleep(.6)
    if 'mInputShown=true' in adb('shell','dumpsys','input_method').decode(errors='replace'):
        remote('BACK')
    take('plex-form')
    first,second=fields()
    if first.get('text')!=address:
        # Some TV keyboards autocomplete or consume the initial navigation key.
        tap(first)
        remote('MOVE_END')
        adb('shell','input','keyevent',*(['KEYCODE_DEL']*60))
        adb('shell','input','text',address)
        time.sleep(.6)
        take('plex-form-reentry')
        first=fields()[0]
    assert first.get('text')==address, 'The fixture URL was not entered'
    confirm=controls().find(".//node[@resource-id='android:id/button1']")
    tap(confirm)
    if not sections.wait(2):
        take('plex-after-confirm')
        if controls().find(".//node[@resource-id='android:id/button1']") is not None:
            tap(controls().find(".//node[@resource-id='android:id/button1']"))
    assert sections.wait(10), 'Missing authorized library request'
    time.sleep(3)
    before=take('plex-library')
    print('Plex fixture returned authorized library sections')
    adb('shell','am','force-stop',sys.argv[1])
    sections.clear()
    adb('shell','am','start','-W','-n',sys.argv[1]+'/org.rivulet.tv.TVActivity')
    assert sections.wait(12), 'Stored Plex access did not survive relaunch'
    time.sleep(3)
    after=take('plex-relaunch')
    assert before.size==after.size
    print('Plex login and relaunch checks passed')
    server.shutdown()
