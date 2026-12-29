"""Fills the app's database with made-up days: `python3 seed.py health.db [DAYS] [EVERY]`. 120 days with a heart rate every 5 minutes when not told. With one every
minute, runs and rides also have a place and a reading for each second, as real ones do, instead of one every 10."""
import sqlite3,random,math,datetime as dt,sys
random.seed(7); db=sqlite3.connect(sys.argv[1]); c=db.cursor(); TZ=-10800
Z=dt.timezone(dt.timedelta(hours=-3)); NOW=int(__import__('time').time())
for t in "minutes summaries manual sleep sleep_stages workouts workout_samples route hrv vo2max".split(): c.execute(f"delete from {t}")
def sets(n,r):
    """The heart rate of each second of a strength workout: sets that take it up and rests in which it falls some 20 to 40 beats."""
    out=[104.0]; up=True; left=45; goal=146
    while len(out)<n:
        out.append(out[-1]+(goal-out[-1])*(.05 if up else .022)); left-=1
        if left==0: up=not up; left=r.randint(35,60) if up else r.randint(80,120); goal=r.randint(138,156) if up else r.randint(96,112)
    return [int(h+r.gauss(0,.8)) for h in out]
day0=dt.datetime.now(Z).date()
DAYS=int(sys.argv[2]) if len(sys.argv)>2 else 120; EVERY=int(sys.argv[3]) if len(sys.argv)>3 else 5
for i in range(DAYS,-1,-1):
    d=day0-dt.timedelta(days=i); s=int(dt.datetime(d.year,d.month,d.day,tzinfo=Z).timestamp())
    gap=i in(17,18,45,46,47)
    if gap: continue
    bed=s-int(random.gauss(20,35))*60; wake=s+int(random.gauss(405,30))*60
    if d.weekday()>=5: wake+=4500
    # sleep
    t=bed;st=[];tot={0:0,1:0,2:0,3:0};cyc=0
    while t<wake:
        for stage,m in ((1,random.randint(15,35)),(2,max(4,int(random.gauss(34-7*cyc,6)))),(1,random.randint(10,25)),(3,int(8+7*cyc+random.randint(0,6))),(0,random.choice([0,0,2,4,9]))):
            if m==0 or t>=wake: continue
            e=min(wake,t+m*60); st.append((t,e,stage)); tot[stage]+=(e-t)//60; t=e
        cyc=min(cyc+1,4)
    asleep=tot[1]+tot[2]+tot[3]; score=max(45,min(95,int(asleep/480*70+tot[2]/90*15+tot[3]/90*12-tot[0]/4)))
    c.execute("insert into sleep(start,end_ts,tz,deep_min,light_min,rem_min,awake_min,score,avg_hr,avg_spo2,is_nap,file,source,in_bed) values(?,?,?,?,?,?,?,?,?,?,0,'seed',3,?)",(bed,wake,TZ,tot[2],tot[1],tot[3],tot[0],score,random.randint(52,60),random.randint(94,97),bed-max(1,int(random.gauss(11,5)))*60))
    c.executemany("insert into sleep_stages values(?,?,?,?)",[(bed,a,b,x) for a,b,x in st])
    c.execute("insert into hrv(start,end_ts,tz,rmssd,windows,used,file,account) values(?,?,?,?,60,52,'seed',2)",(bed,wake,TZ,round(random.gauss(41,6),1)))
    if d.weekday()==5:
        a=s+14*3600+1800; c.execute("insert into sleep(start,end_ts,tz,deep_min,light_min,rem_min,awake_min,score,avg_hr,avg_spo2,is_nap,file,source) values(?,?,?,?,?,?,?,?,?,?,1,'seed',2)",(a,a+2700,TZ,8,30,7,0,None,58,96)); c.execute("insert into sleep_stages values(?,?,?,1)",(a,a,a+2700))
    wo=None
    if d.weekday() in(0,2,4) : wo=(s+18*3600+600,random.randint(28,52),1 if d.weekday()!=2 else 308)
    if d.weekday()==6: wo=(s+9*3600,70,6)
    steps=0;kc=0;dist=0;hrs=[];strs=[];sp=[];walked=[0]*24;rows=[];effort=7
    for m in range(1440):
        ts=s+m*60
        if ts>NOW: break
        h=m/60; sl=ts<wake or (ts>s+86400-1500)
        inwo=wo and wo[0]<=ts<wo[0]+wo[1]*60
        stp=0
        if inwo: stp=random.randint(140,168) if wo[2]!=308 else random.randint(0,20)
        elif not sl:
            p={7:.25,8:.35,12:.4,13:.25,18:.3}.get(int(h),.12)
            if random.random()<p: stp=random.randint(8,105)
        hr=None
        if inwo: hr=int(128+22*math.sin((ts-wo[0])/500)+random.gauss(0,4))
        elif m%EVERY==0: hr=int((55 if sl else 74)+random.gauss(0,3 if sl else 8)+(14 if stp>40 else 0))
        stress=None if m%10 or inwo else max(5,min(95,int(random.gauss(22 if sl else 42,8 if sl else 14))))
        o=None
        if m%60==30 : o=random.choice([95,96,97,98,97,96,94 if sl else 97,92 if sl and random.random()<.2 else 96])
        k=max(0,int(stp/24+ (hr-100)/12)) if (hr and (stp or inwo)) else int(stp/26)
        steps+=stp;kc+=k;dist+=int(stp*.72)
        walked[int(h)]+=stp
        if hr:hrs.append(hr)
        if stress:strs.append(stress)
        if o:sp.append(o)
        # The band's code for the minute: 3 moderate, 4 vigorous, 7 neither. In a workout it comes in the next minute's record.
        code=effort if effort!=7 else (3 if stp>=100 and not inwo else 7)
        effort=(4 if hr>=146 else 3 if hr>=122 else 7) if inwo else 7
        rows.append((ts,TZ,stp or None,int(stp*.72) or None,k or None,k+1,hr,o,stress,code))
    c.executemany("insert into minutes(ts,tz,steps,distance,active_kcal,total_kcal,hr,spo2,stress,intensity,hr_origin,spo2_origin,stress_origin) values(?,?,?,?,?,?,?,?,?,?,1,1,1)",rows)
    # An hour with few steps gets no mark. The band also says when the extremes were.
    mask=sum(1<<h for h,n in enumerate(walked) if n>300); when=lambda field,best: best((r[field],r[0]) for r in rows if r[field])[1]
    load=random.randint(60,140) if wo and wo[0]<NOW else random.randint(0,15)
    vt=random.randint(60,160)
    if not sp: continue # the first half hour of today: nothing to sum up yet
    c.execute("insert into summaries(ts,tz,steps,active_kcal,total_kcal,resting_hr,max_hr,min_hr,avg_hr,avg_stress,max_stress,min_stress,standing_mask,max_spo2,min_spo2,avg_spo2,vitality_total,vitality_today,load_day,load_week,recovery_hours,updated_at,load_level,vitality_low,vitality_medium,vitality_high,steps_band,kcal_band,max_hr_ts,min_hr_ts,min_spo2_ts) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
      (s,TZ,steps,kc,kc+1650,random.randint(54,60),max(hrs),min(hrs),sum(hrs)//len(hrs),sum(strs)//len(strs),max(strs),min(strs),mask,max(sp),min(sp),sum(sp)//len(sp),vt,vt//6,load,load*4,18,min(NOW,s+86400),2,5,9,4,steps,kc,when(6,max),when(6,min),when(7,min)))
    if wo and wo[0]+wo[1]*60<NOW:
        a,n,sport=wo; e=a+n*60; run=sport in(1,6); dm=int(n*60*(2.75 if sport==1 else 6.2)) if run else None
        w=[r[6] for r in rows if a<=r[0]<e and r[6]]
        c.execute("insert into workouts(start,end_ts,tz,sport,file_subtype,duration_s,distance_m,kcal,avg_hr,max_hr,min_hr,steps,avg_pace_s,avg_cadence,ascent_m,descent_m,load,effect,file,phone_gps,vo2_max,vo2_max_level,recovery_hours,anaerobic_effect,load_level) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
          (a,e,TZ,sport,{1:22,6:23,308:8}[sport],n*60,dm,n*10,sum(w)//len(w),max(w),min(w),n*155 if sport==1 else None,int(1000/2.75) if sport==1 else None,160 if sport==1 else None,34 if run else None,31 if run else None,load,3.1,'seed',1 if run else 0,46 if sport==1 else None,4 if sport==1 else None,22,1.2,2))
        # The band reads a strength workout every second.
        if sport==308: c.executemany("insert into workout_samples values(?,?,?,null,null)",[(a,a+q,h) for q,h in enumerate(sets(n*60,random.Random(a)))])
        else:
          each=1 if EVERY==1 else 10; r=random.Random(a) if each==1 else random; x=y=0.0
          for q in range(0,n*60,each):
            c.execute("insert into workout_samples values(?,?,?,?,?)",(a,a+q,int(128+22*math.sin(q/500)+r.gauss(0,3)),2.75+r.gauss(0,.2) if run else None,160 if sport==1 else None))
            if run:
                # A receiver's place strays some metres, slowly.
                if each==1: x=.95*x+r.gauss(0,1e-5); y=.95*y+r.gauss(0,1e-5)
                th=q/(n*60)*2*math.pi; c.execute("insert into route values(?,?,?,?,?,?,0)",(a,a+q,-23.5874+.012*math.sin(th)+.002*math.sin(5*th)+x,-46.6576+.014*math.cos(th)+y,760+15*math.sin(3*th),6))
for j in range(8):
    x=NOW-j*5*86400; c.execute("insert into manual values(?,0,?,null,1)",(x-3600,random.randint(66,88)))
db.commit(); print({t:c.execute(f"select count(*) from {t}").fetchone()[0] for t in "minutes sleep workouts route hrv".split()})
