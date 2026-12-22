"""Run after seed.py: adds body energy to the minutes and synthetic all-day sleep files (0x0A breathing) for the last 60 nights.
python seed_extra.py health.db"""
import sqlite3,random,sys,zlib
from struct import pack
random.seed(11); db=sqlite3.connect(sys.argv[1]); c=db.cursor()
sl=c.execute("select start,end_ts from sleep where is_nap=0 order by start").fetchall()
asleep=lambda t:any(a<=t<b for a,b in sl[max(0,k-1):k+2])
e=45.0; k=0
for ts,hr,st in c.execute("select ts,hr,steps from minutes order by ts").fetchall():
    while k+1<len(sl) and sl[k+1][0]<=ts: k+=1
    e+=(.12 if asleep(ts) else -.045-(.12 if (hr or 0)>110 else 0)-(.02 if (st or 0)>60 else 0)); e=max(5,min(98,e))
    c.execute("update minutes set energy=? where ts=?",(round(e),ts))
MAG=bytes([0xFB,0xFA,0xFC,0xFF,17])
pk=lambda ty,ts,p:MAG+pack("<Q",ts)+bytes([0,ty])+pack(">H",len(p))+p
c.execute("delete from raw_files where subtype=8")
for a,b in sl[-60:]:
    stages=c.execute("select start,end_ts,stage from sleep_stages where session=? order by start",(a,)).fetchall()
    # app ordinals AWAKE LIGHT DEEP REM are the file's own codes 0..3
    body=bytes([0b11110000,1])+pack("<II",a,b)+bytes([80])+pack("<HHI",60,3,a)+bytes([60,58,59])
    t=a+600
    while t<=b:
        body+=pk(0x0A,(t+random.randint(-4,4))*10**9,bytes([0,max(10,min(21,round(random.gauss(14.5,1.5)))),58,3])); t+=600
    body+=pk(0x11,a,b"".join(pack(">H",s<<12|(y-x)//60) for x,y,s in stages))
    raw=pack("<IbBB",b,-12,4,8<<2)+b"\0"+body; raw+=pack("<I",zlib.crc32(raw))
    c.execute("insert into raw_files(key,ts,tz,version,type,subtype,detail,bytes,received_at,parsed) values(?,?,?,4,0,8,0,?,?,1)",(raw[:7].hex(),b,-10800,raw,b*1000))
db.commit(); print(c.execute("select count(energy),min(energy),max(energy) from minutes").fetchone(),c.execute("select count(*) from raw_files").fetchone())
