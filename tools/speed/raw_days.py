"""Run after seed.py and seed_extra.py: the files the band sent each day, whole and valid, as many and as large as a real one sends.
python raw_days.py health.db
A minute file every 50 minutes or so (v4, 16 bytes a minute), the day's summary (v5), and in the all-day sleep files the interval of every
beat, which is most of their size."""
import sqlite3,random,sys,zlib
from struct import pack
random.seed(5); db=sqlite3.connect(sys.argv[1]); c=db.cursor()
def keep(ts,ver,sub,detail,body,at,out):
    raw=pack("<IbBB",ts,-12,ver,sub<<2|detail)+b"\0"+body; raw+=pack("<I",zlib.crc32(raw))
    out.append((raw[:7].hex(),ts,-10800,ver,0,sub,detail,raw,at*1000))
INSERT="insert or replace into raw_files(key,ts,tz,version,type,subtype,detail,bytes,received_at,parsed) values(?,?,?,?,?,?,?,?,?,1)"
c.execute("delete from raw_files where type=0 and subtype=0")
# Groups: steps, kcal, intensity and sport, distance, heart rate, body energy, total kcal, oxygen, stress, light, momentum (the last two empty).
HEAD=bytes([0x9A,0xEC,0xCC,0xCC,0xC8,0x80]); out=[]; run=[]; left=0; n=0
def flush():
    global run
    if run: keep(run[0][0],4,0,0,HEAD+b"".join(pack("<HBBHBBHBBHH",*r[1:]) for r in run),run[-1][0]+90,out)
    run=[]
for ts,st,di,k,tk,hr,o,s,code,en in c.execute("select ts,steps,distance,active_kcal,total_kcal,hr,spo2,stress,intensity,energy from minutes order by ts").fetchall():
    if left==0 or (run and ts!=run[-1][0]+60): flush(); left=random.randint(20,80)
    run.append((ts,st or 0,k or 0,(code or 7)<<5,di or 0,hr or 0,0,(tk or 0)<<10,o or 0,s or 0,0,0)); left-=1
flush(); c.executemany(INSERT,out); n+=len(out); out=[]
SIZE=(4,2,1,1,1,4,1,4,1,1,1,1,3,2,2,1,1,4,1,4,1,2,2,1,1,1,1,2,1,1)
for row in c.execute("select ts,steps,active_kcal,null,resting_hr,max_hr,max_hr_ts,min_hr,min_hr_ts,avg_hr,avg_stress,max_stress,min_stress,standing_mask,total_kcal,recovery_hours,null,max_spo2,max_spo2_ts,min_spo2,min_spo2_ts,avg_spo2,load_day,load_week,load_level,vitality_low,vitality_medium,vitality_high,vitality_total,null,null from summaries").fetchall():
    v=row[1:]; bits=bytearray(4)
    for i,x in enumerate(v):
        if x is not None: bits[i//8]|=128>>i%8
    keep(row[0],5,0,1,bytes(bits)+b"".join((x or 0).to_bytes(z,"little") for x,z in zip(v,SIZE)),row[0]+86400,out)
c.executemany(INSERT,out); n+=len(out)
# One packet of beats every ten minutes, each byte an interval in hundredths of a second.
MAG=bytes([0xFB,0xFA,0xFC,0xFF,17])
for key,raw in c.execute("select key,bytes from raw_files where type=0 and subtype=8").fetchall():
    a=int.from_bytes(raw[10:14],"little"); b=int.from_bytes(raw[14:18],"little"); body=raw[8:-4]; at=body.index(MAG); more=b""; usual=random.gauss(104,5)
    for t in range(a,b,600):
        beats=bytearray(); left=min(600,b-t)*100
        while left>0: x=max(60,min(160,int(random.gauss(usual,5)))); beats.append(x); left-=x
        more+=MAG+pack("<Q",(t+600)*10**9)+bytes([0,1])+pack(">H",len(beats))+bytes(beats)
    new=raw[:8]+body[:at]+more+body[at:]; new+=pack("<I",zlib.crc32(new)); c.execute("update raw_files set bytes=? where key=?",(new,key))
db.commit(); print(n,"files;",c.execute("select subtype,detail,count(*),avg(length(bytes)),sum(length(bytes))/1000000 from raw_files group by type,subtype,detail").fetchall())
