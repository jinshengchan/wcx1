#!/usr/bin/env python3
"""Run the checked-in cache SQL against separate in-memory message and SNS fixtures."""
import pathlib
import re
import sqlite3

ROOT = pathlib.Path(__file__).resolve().parents[2]
source = (ROOT / "app/src/main/java/com/Johnny/wcx/features/items/moments/AutoLikeMoments.kt").read_text()
method = source.split("private fun queryCachedTargetSnsIds", 1)[1].split("private fun processSnsInfo", 1)[0]
sql = re.search(r'val sql = """(.*?)"""', method, re.S)[1]
table_probe = re.search(r'"(SELECT 1 FROM sqlite_master[^"]+)"', method)[1]
message = sqlite3.connect(":memory:")
message.execute("CREATE TABLE message (msgId INTEGER)")
sns = sqlite3.connect(":memory:")
sns.execute("CREATE TABLE SnsInfo (snsId INTEGER, likeFlag INTEGER, sourceType INTEGER, userName TEXT, createTime INTEGER)")
sns.executemany("INSERT INTO SnsInfo VALUES (?, ?, ?, ?, ?)", [
    (1, 0, 0, "a", 5), (2, 0, 0, "b'c", 20), (3, 1, 0, "a", 11),
    (4, None, 0, "a", 10), (5, 0, 1, "a", 7), (0, 0, 0, "a", 50),
])
assert message.execute(table_probe, ("SnsInfo",)).fetchone() is None
assert sns.execute(table_probe, ("SnsInfo",)).fetchone() == (1,)

def run(predicate, users="", args=()):
    query = sql.replace("$likePredicate", predicate).replace("$userFilter", users)
    return [row[0] for row in sns.execute(query, args)]

assert run("IFNULL(likeFlag, 0) = 0") == [2, 4, 1]
assert run("IFNULL(likeFlag, 0) != 0") == [3]
assert run("IFNULL(likeFlag, 0) = 0", "AND userName IN (?)", ("b'c",)) == [2]
assert run("IFNULL(likeFlag, 0) = 0", "AND userName NOT IN (?)", ("b'c",)) == [4, 1]
assert run("IFNULL(likeFlag, 0) = 0", "AND userName IN (?)", ("unknown",)) == []
print("PASS: separate/missing table, source restrictions, prioritization, like state, filters and empty results")
