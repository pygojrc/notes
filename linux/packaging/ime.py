import os
import base64
import sys
from gi.repository import Gio, GLib

bus = Gio.bus_get_sync(Gio.BusType.SESSION, None)
service = "org.freedesktop.portal.Fcitx"
interface = "org.fcitx.Fcitx.InputContext1"

def invoke(path, iface, method, signature=None, args=None):
    value = GLib.Variant(signature, args) if signature else None
    return bus.call_sync(service, path, iface, method, value, None,
                         Gio.DBusCallFlags.NO_AUTO_START, 350, None).unpack()

if "--check" in sys.argv:
    version, = invoke("/org/freedesktop/portal/inputmethod", "org.fcitx.Fcitx.InputMethod1", "Version")
    sys.exit(0 if version >= 1 else 1)

options = [("program", "xiaoyu-notes"), ("display", "x11:" + os.environ["DISPLAY"])]
path, _ = invoke("/org/freedesktop/portal/inputmethod", "org.fcitx.Fcitx.InputMethod1",
                 "CreateInputContext", "(a(ss))", (options,))

def call(method, signature=None, *args):
    return invoke(path, interface, method, signature, args)

def commit(conn, sender, obj, iface, name, params):
    print("C" + base64.b64encode(params.unpack()[0].encode()).decode(), flush=True)

bus.signal_subscribe(service, interface, "CommitString", path, None, Gio.DBusSignalFlags.NONE, commit)
loop = GLib.MainLoop()
def read(source, condition):
    line = bytearray()
    while True:
        b = os.read(0, 1)
        if not b or b == b"\n":
            break
        line.extend(b)
    line = line.decode()
    if not line:
        loop.quit()
        return False
    try:
        command, *values = line.split()
        if command == "K":
            sym, state, up, time = map(int, values)
            events, handled = call("ProcessKeyEventBatch", "(uuubu)", sym, 0, state, bool(up), time)
            text = "".join(value for kind, value in events if kind == 0)
            print(str(int(handled)) + ":" + base64.b64encode(text.encode()).decode(), flush=True)
        elif command == "R":
            call("SetCursorRect", "(iiii)", *map(int, values))
        elif command in ("FocusIn", "FocusOut", "Reset"):
            call(command)
    except Exception:
        loop.quit()
        return False
    return True

call("SetCapability", "(t)", 0)
GLib.io_add_watch(sys.stdin, GLib.IO_IN | GLib.IO_HUP, read)
print("ready", flush=True)
try:
    loop.run()
finally:
    call("DestroyIC")
