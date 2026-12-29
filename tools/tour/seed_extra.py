"""Run after seed.py: adds body energy to the minutes, the light and the movement of each minute for the last 40 days, synthetic
all-day sleep files (movement of every second and the time between beats, which sways as one breathes) for the last NIGHTS (60 when not told), of
which the last has 40 minutes in which the breathing stops now and then, the one before has none and the one before that has hours of them, and
what the band says of each workout: the other fields of its summary and the calories of every second.
python seed_extra.py health.db [NIGHTS]"""
import math,sqlite3,random,sys,zlib
from struct import pack
random.seed(11); db=sqlite3.connect(sys.argv[1]); c=db.cursor()
sl=c.execute("select start,end_ts from sleep where is_nap=0 order by start").fetchall()
asleep=lambda t:any(a<=t<b for a,b in sl[max(0,k-1):k+2])
e=45.0; k=0
for ts,hr,st in c.execute("select ts,hr,steps from minutes order by ts").fetchall():
    while k+1<len(sl) and sl[k+1][0]<=ts: k+=1
    e+=(.12 if asleep(ts) else -.045-(.12 if (hr or 0)>110 else 0)-(.02 if (st or 0)>60 else 0)); e=max(5,min(98,e))
    c.execute("update minutes set energy=? where ts=?",(round(e),ts))
def lit(first):
    """As a band gives them whose option was turned on on the day FIRST: lamps by day and dimmer ones at night, a way out in the sun, dark while asleep."""
    global k; k=0; out=day=None; c.execute("update minutes set light=0,body_momentum=0")
    for ts,hr,st in c.execute("select ts,hr,steps from minutes where ts>=? order by ts",(first,)).fetchall():
        while k+1<len(sl) and sl[k+1][0]<=ts: k+=1
        local=ts-10800; h=local%86400/3600
        if local//86400!=day:
            day=local//86400; free=(day+3)%7>=5; a=random.uniform(8.6,10.5) if free else random.uniform(7.2,7.9); b=random.uniform(12,12.6)
            out=[(a,a+random.uniform(.6,2) if free else a+random.uniform(.2,.5)),(b,b+random.uniform(.1,.6))]; lamp=random.uniform(140,320)
        if asleep(ts): light=random.choice([0]*30+[1,2,40]); move=random.choice([0]*6+[random.randint(60,900)])
        else:
            sun=any(x<=h<y for x,y in out)
            light=random.lognormvariate(9.4,.8) if sun else random.lognormvariate(math.log(lamp if h<18 else 60 if h<21.5 else 14),.35)
            steps=st or 0; move=random.gauss(11000,1500) if (hr or 0)>118 else random.gauss(3200+38*steps,500) if steps>20 else random.lognormvariate(7.1,.7)
        c.execute("update minutes set light=?,body_momentum=? where ts=?",(max(0,min(65530,int(light))),max(0,min(65535,int(move))),ts))
lit(c.execute("select max(ts) from minutes").fetchone()[0]-40*86400)
MAG=bytes([0xFB,0xFA,0xFC,0xFF,17])
pk=lambda ty,ts,p:MAG+pack("<Q",ts)+bytes([0,ty])+pack(">H",len(p))+p
def night(a,b,stages):
    """0x00 of one night: which seconds moved."""
    move=bytearray(b-a)
    for x,y,s in stages:
        t=x
        while (t:=t+int(random.expovariate({0:30,1:7,2:2,3:8}[s]/3600))+1)<y: n=min(b-t,1+int(random.expovariate(1/(12 if s==0 else 4)))); move[t-a:t-a+n]=b"\1"*n
    out=b""
    for t in range(0,b-a,600):
        codes=[1 if t+q<b-a and move[t+q] else 2 for q in range(600)]; end=(a+t+600)*10**9
        out+=pk(0,end,bytes(codes[q]<<6|codes[q+1]<<4|codes[q+2]<<2|codes[q+3] for q in range(0,600,4)))
    return out
def beats(a,b,stages,stops=(),lively=1):
    """0x01 of one night: the time between beats, in tens of ms. It sways at the pace of the breathing, most in deep sleep and little in REM.
    In STOPS, seconds from one time to another, the breathing stops each 45 s: the heart slows down through each pause and hurries once the air is back.
    LIVELY says how much all but those pauses varies. The light is some 8 ms off at each beat and is looked at 25 times a second, hence steps of 40 ms."""
    usual=random.gauss(14.6,.5); mean={0:880,1:1040,2:1090,3:980}; depth={0:4,1:32,2:45,3:13}; late=random.uniform(0,6000); out=b""; t=a; breath=pause=0.0; k=0; last=round(t*25)
    while t<b:
        first=t; said=bytearray()
        while t<min(b,first+600):
            while k+1<len(stages) and t>=stages[k][1]: k+=1
            s=stages[k][2]; pace=usual+(1.1 if s==3 else -.4 if s==2 else 0)+.6*math.sin((t+late)/900)
            stopping=any(x<=t<y for x,y in stops)
            sway=80*(pause/.6 if pause<.6 else 1-2*(pause-.6)/.15 if pause<.75 else (pause-.75)/.25-1) if stopping else lively*(0 if stops else 18*math.sin(t/4))+25*math.sin(t/140)
            gap=max(600,min(2000,mean[s]+lively*(depth[s]*math.sin(breath)+random.gauss(0,9))+sway))
            t+=gap/1000; at=round((t+random.gauss(0,.008))*25); said.append((at-last)*4); last=at; breath+=2*math.pi*pace/60*gap/1000; pause=(pause+gap/45000)%1 if stopping else 0
        out+=pk(0x01,int(first*1000),bytes(said))
    return out
c.execute("delete from raw_files where subtype=8 and type=0")
for a,b in sl[-(int(sys.argv[2]) if len(sys.argv)>2 else 60):]:
    stages=c.execute("select start,end_ts,stage from sleep_stages where session=? order by start",(a,)).fetchall()
    # app ordinals AWAKE LIGHT DEEP REM are the file's own codes 0..3
    body=bytes([0b11110000,1])+pack("<II",a,b)+bytes([80])+pack("<HHI",60,3,a)+bytes([60,58,59])
    stops={sl[-1][0]:[(a+9000,a+11400)],sl[-2][0]:[(a,a)],sl[-3][0]:[(a+3600,a+14400)]}.get(a,())
    lively=c.execute("select rmssd from hrv where start=?",(a,)).fetchone()[0]/35
    body+=night(a,b,stages)+beats(a,b,stages,stops,lively)
    body+=pk(0x11,a,b"".join(pack(">H",s<<12|(y-x)//60) for x,y,s in stages))
    raw=pack("<IbBB",b,-12,4,8<<2)+b"\0"+body; raw+=pack("<I",zlib.crc32(raw)); key=raw[:7].hex()
    c.execute("insert into raw_files(key,ts,tz,version,type,subtype,detail,bytes,received_at,parsed) values(?,?,?,4,0,8,0,?,?,1)",(key,b,-10800,raw,b*1000))
    # What the page of a night reads from its file, it finds by these. The app works the variability out from the beats, as it does with a band's.
    c.execute("update sleep set file=? where start=?",(key,a)); c.execute("update hrv set file=?,rmssd=null,account=null where start=?",(key,a))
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
