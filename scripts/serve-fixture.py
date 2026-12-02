"""Serve the pinned real frontend/API with synthetic data, no device or third-party writes."""
import os,sys,pathlib,tempfile,json
original=pathlib.Path(sys.argv[1]).resolve()
sys.path.insert(0,str(original))
from tests.make_sample_db import seed
tmp=pathlib.Path(tempfile.mkdtemp(prefix="airspace-ios-fixture-"))
db=tmp/'aircraft.db'
seed(str(db),days=21)
os.environ["AIRSPACE_DB"]=str(db)
from backend import server,alerts,flights_log,flights_cache,live_terminal,network_status,healthchecks
from http.server import ThreadingHTTPServer
alerts.DB_PATH=tmp/'alerts.sqlite3'
server.STATE=tmp/'state'
server.version_info=lambda refresh=False:{"version":server.VERSION,"available":False,"configured":False}
flights_log.read_cached=lambda force=False:{"flights":[],"cached":True,"refreshing":False,"source":"fixture"}
flights_cache.read=lambda regs:{"aircraft":{}}
live_terminal.stream=lambda handler:handler.send_json({"error":"No physical receiver in fixture"},503)
network_status.snapshot=lambda:{"ok":False,"error":"Fixture"}
healthchecks.snapshot=lambda refresh=False:{"checks":[]}
# Only preferences and alert-rule test writes are allowed, and both use temporary SQLite.
class Fixture(server.App):
    def do_POST(self):
        path=self.get_query()[0]
        if path not in ("/api/preferences","/api/alerts/rule","/api/alerts/delete"):
            return self.send_json({"error":"External and system writes disabled in fixture"},403)
        return super().do_POST()
ThreadingHTTPServer.daemon_threads=True
ThreadingHTTPServer(("127.0.0.1",18088),Fixture).serve_forever()
