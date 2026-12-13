"""Run the Room DAO query text against disposable SQLite data (no Android host)."""
from pathlib import Path
import re
import sqlite3

src = Path(__file__).resolve().parents[1] / "app/src/main/java/com/Johnny/wcx/features/items/payment"
dao = (src / "stats/RedPacketStatsDao.kt").read_text(encoding="utf-8")
queries = {
    name: query.strip('"')
    for query, name in re.findall(r'@Query\(\s*(""".*?"""|"[^"]+")\s*\)\s*suspend fun (\w+)', dao, re.S)
}
db = sqlite3.connect(":memory:")
db.executescript("""
    CREATE TABLE red_packet_records(id INTEGER PRIMARY KEY, accountId TEXT, sendId TEXT, timestamp INTEGER,
        money REAL, missedReason TEXT, senderName TEXT, chatName TEXT, msgType TEXT, UNIQUE(accountId,sendId));
    INSERT INTO red_packet_records VALUES
        (1,'A','old',99,2.0,NULL,'','',''),
        (2,'A','same',100,0.1,NULL,'','',''),
        (3,'B','same',100,100.0,NULL,'','',''),
        (4,'A','new',199,0.2,NULL,'','',''),
        (5,'A','miss',199,14.0,'missed','','',''),
        (6,'A','next',200,99.0,NULL,'','',''),
        (7,NULL,NULL,101,10000.0,NULL,'','','');
""")

def results(name, account="A", limit=200):
    return db.execute(queries[name], {"accountId": account, "start": 100, "end": 200, "limit": limit}).fetchall()

assert results("stats") == [(2, 0.3, 1)]
assert results("stats", "B") == [(1, 100.0, 0)]
assert results("stats", "") == [(0, 0.0, 0)]
assert results("firstTimestamp") == [(99,)]
assert results("firstTimestamp", "B") == [(100,)]
assert results("firstTimestamp", "missing") == [(None,)]
assert sorted(results("amounts"), key=str) == [(100, 0.1), (199, 0.2), (199, None)]
assert [r[0] for r in results("records")] == [5, 4, 2]
db.executemany("INSERT INTO red_packet_records(accountId,sendId,timestamp,money) VALUES ('A',?,150,0.01)",
               [(str(i),) for i in range(210)])
assert len(results("records")) == 200
assert len(results("records", limit=-1)) == 213
assert results("stats") == [(212, 2.4, 1)]
results("clear")
assert results("stats") == [(0, 0.0, 0)]
assert db.execute("SELECT id FROM red_packet_records ORDER BY id").fetchall() == [(1,), (3,), (6,), (7,)]
print("PASS: 13 account, date, amount, ordering, export and scoped deletion checks")
