"""Run after seed.py: adds body energy to the minutes, synthetic all-day sleep files (0x0A breathing) for the last 60 nights,
and what the band says of each workout: the other fields of its summary and the calories of every second.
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
c.execute("delete from raw_files where subtype=8 and type=0")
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
def seconds(sport,n):
    """0 or 1 calorie a second: sets and rests for strength, a slow start and a hard end for the others."""
    left=0.0; out=[]; level=1.0; until=0
    for q in range(n):
        if q>=until: level=(random.uniform(1.1,1.6) if level<1 else random.uniform(.35,.6)) if sport==308 else .7+.5*q/n+random.uniform(-.12,.12); until=q+random.randint(60,150)
        left+=(7.5 if sport==308 else 10.5)*level/60; whole=int(left); left-=whole; out.append(whole)
    return out
c.execute("delete from raw_files where type=1"); c.execute("delete from workout_fields")
for a,n,sport,sub,dm in c.execute("select start,duration_s,sport,file_subtype,distance_m from workouts where file='seed'").fetchall():
    kc=seconds(sport,n); active=sum(kc); hr=[int(128+random.gauss(0,4)) for _ in kc]
    # Strength v3: validity, then stretches of heart, calories, oxygen and stress. The others v1: height first, calories in the high half of a byte.
    if sub==8: ver=3; body=bytes([0xCC,0xCC])+pack("<IIB",n,a,0)+b"".join(bytes([h,k,0,0]) for h,k in zip(hr,kc))
    else: ver=1; body=bytes([0xCC,0xCC])+pack("<fIIB",760.0,n,a,0)+b"".join(bytes([k<<4,h,0,0]) for h,k in zip(hr,kc))
    raw=pack("<IbBB",a,-12,ver,1<<7|sub<<2)+b"\0"+body; raw+=pack("<I",zlib.crc32(raw))
    c.execute("insert into raw_files(key,ts,tz,version,type,subtype,detail,bytes,received_at,parsed) values(?,?,?,?,1,?,0,?,?,1)",(raw[:7].hex(),a,-10800,ver,sub,raw,a*1000))
    total=int(active*1.35); c.execute("update workouts set kcal=? where start=?",(total,a)); f={3:n,6:active,7:total}
    if sport==1:
        pace=c.execute("select avg_pace_s from workouts where start=?",(a,)).fetchone()[0]
        f|={5:dm,8:pace-random.randint(35,60),10:pace,11:round(3600/pace,1),14:random.randint(174,186),142:random.randint(238,262),153:1690+random.randint(-20,20),154:3540+random.randint(-40,40),156:7860+random.randint(-90,90),155:16900+random.randint(-200,200)}
    if sport==6: f|={5:dm,11:round(dm/n*3.6,1),12:round(dm/n*3.6*1.7,1),22:792,23:741}
    c.executemany("insert into workout_fields values(?,?,?)",[(a,k,v) for k,v in f.items()])
db.commit(); print(c.execute("select count(energy),min(energy),max(energy) from minutes").fetchone(),c.execute("select count(*) from raw_files").fetchone())
