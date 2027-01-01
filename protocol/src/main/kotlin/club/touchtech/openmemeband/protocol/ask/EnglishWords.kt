package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.ask.Limit.Than
import club.touchtech.openmemeband.protocol.ask.Understood.Why

/** The pulse, by any of its names. */
private const val PULSE = "(heart rate|heart rates|heartrate|heartbeat|heartbeats|heart beat|heart beats|hr|pulse|bpm|beats per minute|heart rhythm)"

/** While one sleeps. */
private const val ASLEEP = "(asleep|while (asleep|sleeping|i sleep|i slept|i am asleep|i was asleep)|during [(my|the)] (sleep|night)|in my sleep|overnight|at night|when (asleep|sleeping|i am asleep)|of the night|through the night)"

/** What stands before a name and says nothing of it. */
private const val MY = "(my|the|a|an)"
private const val USUAL = "(normal|usual|average|typical|baseline|recommended|expected|ideal)"

internal fun Lexicon.englishWords() {
    nights()
    numbers()
    doings()
    workouts()
    notes()
    asking()
    comparing()
    causing()
    refusing()
    fillers()
}

private fun Lexicon.thing(key: String, patterns: String) = say(Sense.Thing(key), patterns)
private fun Lexicon.act(verb: Verb, patterns: String) = say(patterns) { Sense.Act(verb, tense) }

private fun Lexicon.nights() {
    thing(
        "sleep",
        "sleep; of sleep; (hours|hour|minutes|amount) of sleep; sleep (duration|time|times|length|hours|amount|total); (total|overall) sleep [(time|duration|hours)]; time (asleep|spent (asleep|sleeping)|sleeping); (hours|hour) (slept|asleep); nightly sleep",
    )
    say(listOf(Sense.Thing("sleep"), Sense.Of(Measure.NIGHTS)), "(night|nights) of sleep; (sleep|sleeping) (night|nights); (night|nights) (sleep|rest|of rest)")
    thing("deep", "deep; [of] [$MY] deep sleep [(time|duration|stage|stages|hours)]; (hours|hour|minutes|amount) of deep sleep; (slow wave|restorative) sleep")
    thing("rem", "rem; of rem; [of] [$MY] rem sleep [(time|duration|stage|stages|hours)]; (hours|hour|minutes|amount) of rem [sleep]; dream sleep")
    thing("light", "[of] [$MY] (light|core) sleep [(time|duration|stage|stages|hours)]; (hours|hour|minutes|amount) of light sleep")
    thing("awake", "awake; time (awake|spent awake); (hours|hour|minutes) (awake|spent awake); awake time; wakefulness")
    act(Verb.STAY_AWAKE, "({stay}|{lie}) (awake|up)")
    thing("bedtime", "bedtime; bedtimes; bed time; bed times; (sleep|sleeping) start [time]; (time|hour) (i|that i) (go|went) to (bed|sleep); sleep onset; time to go to bed")
    thing("wake", "(wake|waking|wakeup) [up] (time|times|hour); wakeup; (time|hour) (i|that i) (wake|woke|get|got) up; get up time; rise time; (end|ending) of my sleep")
    thing(
        "bedtime_off",
        "sleep (consistency|regularity|schedule|routine|pattern|patterns|irregularity|timing|rhythm); sleeping (schedule|routine|pattern|patterns); (consistency|regularity|irregularity) (of|in) my (sleep|bedtime|bedtimes); " +
            "bedtime (consistency|regularity|variation|variability|routine|schedule); social (jetlag|jet lag); (consistent|regular|irregular) (sleep|bedtime|bedtimes|sleep schedule|sleep times)",
    )
    for ((words, more) in listOf("" to null, "longer" to Cue.MORE, "more time" to Cue.MORE, "less time" to Cue.LESS, "less" to Cue.LESS, "a long time" to Cue.MUCH, "long" to Cue.MUCH, "forever" to Cue.MUCH)) {
        say("{do} it take [me] $words to (fall|get to|go to|drift off to) (asleep|sleep); it (takes|took|has taken|is taking) [me] $words to (fall|get to|go to) (asleep|sleep); {take} [me] $words to (fall|get to) (asleep|sleep)") {
            listOfNotNull(Sense.Act(Verb.DOZE_OFF, tense), more)
        }
    }
    thing("until_asleep", "sleep latency; latency; (time|minutes) (to|until i|before i|it takes to|it takes me to) (fall|fell|get to) (asleep|sleep); time to sleep")
    thing("sleep_score", "[$MY] sleep (score|scores|quality|rating|points|grade); (score|quality) (of|for) my (sleep|night|nights)")
    say("(score|scores)") { listOf(Sense.Thing("sleep_score"), Sense.Of(Measure.POINTS)) }
    thing("rating", "(rating|grade|score) i (gave|give) [to] my (sleep|night|nights); my own (rating|score) of my (sleep|night)")
    act(Verb.MOVE, "{move} [(in bed|in my sleep|around)]; {toss} [(and turn|and turning|and turned|around)] [(in bed|in my sleep)]")
    thing("wakeups", "awakenings; awakening; wakeups; (sleep|night) interruptions; interruptions; (wake|waking) ups; (number of|how many) (awakenings|wakeups); nighttime (awakenings|wakeups)")
    say(listOf(Sense.Thing("sleep"), Cue.NEED), "sleep (debt|deficit|need|needs|goal need); [hours of] sleep (i owe|owed); lack of sleep; sleep deprived; sleep deprivation; {catch} up on sleep")
    thing("moves", "(movement|movements) $ASLEEP; (restlessness|restless) [(sleep|nights|night|in bed)]; tossing and turning")
    thing("evening_light", "(light|lights) (before (bed|bedtime|sleep|sleeping|going to bed|going to sleep)|in the evening); evening light")
    thing("night_light", "(light|lights) ($ASLEEP|in [(the|my)] (bedroom|room)); night light; bedroom light")
    thing("bright_light", "(bright|natural|day|sun) light; daylight; sunlight; light exposure; (time|minutes|hours) (in|of|in the|outside in the) (sun|sunlight|daylight|bright light); sun exposure; light")
}

private fun Lexicon.numbers() {
    // The heart
    thing("resting_hr", "resting $PULSE; rhr; resting; $PULSE at rest; [$MY] heart; basal $PULSE; $PULSE when (resting|at rest)")
    thing("sleep_hr", "(nightly|nighttime|sleeping|overnight|sleep|asleep) $PULSE; $PULSE $ASLEEP")
    thing("night_low", "(nightly|overnight) low")
    say(listOf(Sense.Thing("night_low"), Cue.SMALLEST), "(lowest|minimum|min) (nightly|nighttime|sleeping|overnight|resting|) $PULSE $ASLEEP; (lowest|minimum|min) (nightly|nighttime|sleeping|overnight) $PULSE")
    thing("heart_rate", PULSE)
    thing("hr_max", "(max|maximum|maximal) $PULSE; $PULSE (max|maximum|peak); peak $PULSE; hrmax; hr max")
    say(listOf(Sense.Thing("hr_max"), Cue.GREATEST), "(highest|top|fastest) $PULSE")
    thing("hr_min", "(min|minimum|minimal) $PULSE; $PULSE (min|minimum); hrmin")
    say(listOf(Sense.Thing("hr_min"), Cue.SMALLEST), "(lowest|slowest) $PULSE")
    thing("hrv", "hrv; $PULSE (variability|variation); variability; hr variability; rmssd")
    say(
        listOf(Sense.Thing("alerts"), Sense.Of(Measure.TIMES)),
        "[(high|low|elevated)] [$PULSE] (alert|alerts|warning|warnings|notification|notifications|alarm|alarms) [(for|about|of|on) [(my|a|high|low|a high|a low|my high|my low)] [$PULSE]]; " +
            "[(the|my) band] (warned|alerted|warns|alerts) me [(about|of|that|for) [(my|a|high|low|a high|a low)] [$PULSE]]",
    )

    thing("pressure", "blood pressure; blood pressures; pressure; bp; pressure (reading|readings)")
    thing("systolic", "systolic [(blood pressure|pressure|bp|reading|number)]; (top|upper) number")
    thing("diastolic", "diastolic [(blood pressure|pressure|bp|reading|number)]; (bottom|lower) number")

    // Breathing
    thing("spo2", "spo 2; spo; sp o 2; o 2 [(sat|sats|level|levels|saturation)]; [blood] oxygen [(level|levels|saturation|sat|sats)]; oxygenation; saturation; oxygen in my blood; sats")
    say(Sense.Thing("spo2_alerts"), "[low] [blood] oxygen (alert|alerts|warning|warnings|notifications)")
    thing("breathing", "(breathing|respiratory|respiration|breath) (rate|rates|frequency); respiration; (breaths|breath) [(per|a) minute]; respirations [(per|a) minute]")
    act(Verb.BREATHE, "{breathe} [(per|a) minute]")
    thing("cpap_use", "cpap; bipap; (cpap|bipap|mask) (use|usage|time|hours|compliance|adherence|therapy); (hours|time|minutes) (on|with|of) [(my|the)] (cpap|bipap|mask); mask")
    thing(
        "cpap_events",
        "ahi; (apneas|apnea|apnoeas|apnoea|events|hypopneas|pauses|apnea events) (per|an|each) hour; apneas; apnoeas; (apnea|apnoea|breathing|respiratory) (events|event|pauses|index|index score); " +
            "(apnea|apnoea) hypopnea index; (cpap|bipap) events; residual (apneas|events)",
    )

    // Moving
    thing("steps", "steps; step; step (count|counts|total|totals); steps (count|taken|walked); (number|count) of steps")
    thing(
        "active",
        "active (minutes|time|hours|minute); (minutes|time|hours) (active|of activity|of [physical] activity|of movement|spent active|being active|of cardio); [physical] activity [(level|levels|minutes|time)]; active; exercise (minutes|time); " +
            "intensity minutes; zone minutes; cardio",
    )
    say(listOf(Sense.Thing("active"), Cue.LOW), "sedentary; inactive; sedentary (time|hours|minutes)")
    act(Verb.STAND, "{stand} [up]; {be} on my feet")
    thing("standing", "(stand|standing) (hours|time|hour|minutes); (hours|hour|time|minutes) (standing|stood|on my feet); standing")
    thing("distance", "distance; distances; mileage; distance (walked|covered|traveled|travelled|moved); (total|walking) distance")
    thing(
        "active_kcal",
        "calorie; calories; kcal; cals; cal; active (calories|calorie|energy|kcal) [burned]; (calories|kcal|cals|calorie|energy) (burned|burnt|spent|burn|expended|expenditure); (movement|move|exercise|activity) calories; calories from (activity|moving|exercise)",
    )
    thing("total_kcal", "total (calories|kcal|energy|calorie) [(burned|burnt|burn|spent|expenditure)]; (calories|kcal) (burned|burnt) in total; total daily energy expenditure; tdee; total burn")
    thing("floors", "floors; floor; stairs; flights [of stairs]; flight of stairs; floors (climbed|walked); stairs climbed; staircases")
    act(Verb.CLIMB, "{climb} [(up|the|the stairs|stairs)]")
    thing("climb", "elevation [gain]; (elevation|height|altitude) (gain|gained|climbed); ascent; altitude; (total|elevation) climb; vertical gain; hill climbing")
    thing("movement", "movement (score|index|points)")

    // What the body can do
    thing(
        "vo2",
        "vo 2; vo; vo 2 max; vo 2max; [cardio] fitness [(level|levels|score)]; (cardio|cardiovascular|aerobic|cardiorespiratory) (fitness|capacity|endurance); physical (fitness|condition|shape); endurance; stamina; how fit; fit; in shape; out of shape; conditioning",
    )
    say(listOf(Sense.Thing("vo2"), Cue.MORE), "fitter")
    thing("effort", "effort; exertion; strain; (training|exercise|workout|cardio|daily) (load|strain|effort); load")

    // The body
    thing("weight", "weight; body weight; bodyweight; body mass; my scale; kilos; kilo; kg; pounds; lbs; lb; how heavy; heavy")
    thing("body_fat", "[body] fat [(percentage|percent|%|level|levels|ratio|rate|mass)]; (percentage|percent|%) [of] [body] fat; bf")
    thing("visceral", "visceral [fat] [(level|levels|rating)]; belly fat")
    thing("muscle", "(muscle|muscles) [(mass|percentage|percent|%|ratio)]; skeletal muscle [(mass|percentage)]; (percentage|percent|%) [of] muscle")
    thing("lean_mass", "lean (mass|body mass|weight|body weight); fat free mass")
    thing("bmi", "bmi; body mass index")
    thing("bmr", "bmr; (basal|resting) (metabolic rate|metabolism|calories|energy); metabolism; metabolic rate")
    thing("body_water", "body water [(percentage|percent|%|mass)]; water in my body")
    thing("bone_mass", "bone (mass|weight|density)")
    thing("height", "height; how tall")

    // How rested it is
    thing("readiness", "readiness [score]; recovery [score]; recovered")
    say(listOf(Sense.Thing("readiness"), Cue.HOW), "({be}|{have}) i [(fully|well|really)] recovered; did i [(fully|really)] recover")
    act(Verb.REST, "[well] {rest} [(up|well)]; {recover}")
    say(
        listOf(Sense.Thing("readiness"), Cue.HOW),
        "({be}|am i|was i) [(i|fully)] (ready|fit) (to|for) [(a|my)] (train|training|run|exercise|workout|work out|working out|lift|ride|swim|race|gym|hard workout|go hard|go for a run); am i ready; [how] ready am i; " +
            "(should|can|could|may) i (train|run|work out|exercise|lift|rest|go hard|take it easy|go to the gym|go for a run|take a rest day|push [myself]|swim|ride|cycle|hit the gym) [(today|hard|now)]; " +
            "is it (ok|okay|safe|good|a good idea|a good day|wise|smart) to (train|run|work out|exercise|lift|rest|go hard|go to the gym) [today]; is today a (good|bad) day to (train|run|work out|exercise|lift|rest)",
    )
    thing("stress", "stress; stress (level|levels|score); stressed [out]; stressful; tension; tense")
    say(Sense.Thing("stress_alerts"), "stress (alert|alerts|warning|warnings|notifications)")

    // What is measured by others, or typed
    thing("glucose", "[blood] (glucose|sugar) [(level|levels)]; blood sugars; sugar in my blood")
    thing("skin_temp", "(skin|wrist) (temperature|temp|temps|temperatures); (nightly|sleeping|nighttime|overnight) temperature; temperature $ASLEEP")
    thing("body_temp", "[body] (temperature|temp|temperatures); fever")
    thing("basal_temp", "basal [body] (temperature|temp)")
    thing("water", "water; hydration; hydrated; (glasses|glass|cups|cup|liters|litres|liter|litre|ounces|oz|bottles|amount|ml) of water; water (intake|consumption|drunk|consumed); fluid; fluids; fluid intake")
    thing(
        "food",
        "(calories|calorie|kcal|cals) (eaten|consumed|in|intake|ingested|taken in|i ate|i eat|i consumed|i have eaten); (calorie|calorific|caloric|food|energy) (intake|consumption); food; diet; nutrition; meals; (calories|kcal) from food; what i (ate|eat)",
    )
    thing("protein", "protein; proteins; protein intake; (grams|amount) of protein")
    thing("carbs", "(carb|carbs|carbohydrate|carbohydrates) [intake]; (grams|amount) of (carbs|carbohydrates)")
    thing("energy", "energy [(level|levels)] [(in the morning|when i wake up|this morning|on waking)]; morning energy; how (energized|energetic)")
    say(listOf(Sense.Thing("energy"), Cue.HIGH), "energized; energetic; refreshed; full of energy")
    say(listOf(Sense.Thing("energy"), Cue.LOW), "tired; exhausted; fatigued; fatigue; tiredness; exhaustion; sleepy; drained; groggy; low energy; low on energy; worn out")
    thing("mood", "mood; moods; my state of mind; emotional state; happiness")
    say(listOf(Sense.Thing("mood"), Cue.HIGH), "happy; happiest; cheerful")
    say(listOf(Sense.Thing("mood"), Cue.LOW), "sad; unhappy; saddest")
    thing("mindfulness", "meditation; meditations; mindfulness [(minutes|time|sessions)]; (minutes|time|hours) (meditating|of meditation); mindful minutes; meditation (minutes|time)")
    act(Verb.MEDITATE, "{meditate}")
    thing("symptoms", "symptom; symptoms")
}

private fun Lexicon.doings() {
    act(Verb.SLEEP, "{sleep}; asleep; {get} some sleep; {rest} at night")
    act(Verb.GO_TO_BED, "{go} to (bed|sleep); {get} (to|in|into) bed; {lie} down; {hit} the (hay|sack); {go} back to (bed|sleep); {turn} in; {call} it a night; in bed; into bed; to bed")
    act(Verb.FALL_ASLEEP, "{fall} asleep; {get} to sleep; {doze} off; {drift} off; {nod} off")
    act(Verb.WAKE, "{wake} [up]; {get} (up|out of bed); {rise}; awoke; awoken; {wake} myself up; out of bed; {be} up")
    act(Verb.WALK, "{walk}; {walk} around; {go} on foot")
    act(Verb.WEIGH, "{weigh} [(myself|in)]; {step} on the scale")
    act(Verb.LOSE, "{lose} [(weight|pounds|kilos|kg|lbs)]; {slim} [down]; {shed} [(pounds|kilos|weight|kg)]")
    act(Verb.GAIN, "{gain} [(weight|pounds|kilos|kg|lbs)]; {put} on [(weight|pounds|kilos|kg|lbs)]")
    act(Verb.DRINK, "{drink}; {consume}")
    act(Verb.EAT, "{eat}; {consume}")
    // "Take in" alone is also half of "how long did my run take in November".
    say("(calories|kcal|cals) (did|have) i (take|taken) in") { listOf(Sense.Thing("food"), Sense.Told(Tense.PAST)) }
    say("(calories|kcal|cals) do i take in") { listOf(Sense.Thing("food"), Sense.Told(Tense.PRESENT)) }
    act(Verb.BURN, "{burn} [off]")
    act(Verb.USE, "{use}; {wear}")
    act(Verb.MEASURE, "{measure}; {check}; {log}; {take} my (blood pressure|pressure|temperature|bp)")
}

private fun Lexicon.workouts() {
    say(
        Sense.Sport(null),
        "workout; workouts; training; trainings; exercise; exercises; physical exercise; class; classes; session; sessions; (training|workout|exercise) (session|sessions|workout|workouts); work outs",
    )
    say(listOf(Sense.Sport(null), Sense.Of(Measure.SPORTS)), "sport; physical activity; [what] (type|kind|sort) of (workout|training|exercise|sport|activity)")
    say(listOf(Sense.Sport(null), Sense.Of(Measure.SPORTS, many = true)), "[different] sports; [different] physical activities; [different] (types|kinds|sorts) of (workout|workouts|training|exercise|exercises|sport|sports|activity|activities)")
    say(listOf(Sense.Sport(null), Sense.Of(Measure.SPORTS), Cue.OF_ALL), "favorite (sport|workout|exercise|activity); favourite (sport|workout|exercise|activity)")
    say(listOf(Sense.Sport(null), Sense.Per(Grain.SPORT, each = true)), "[(in|on|for|of|with)] each (sport|activity|(type|kind) of (workout|exercise|sport|activity)); (by|per) (sport|activity|(type|kind) [of (workout|exercise|sport|activity)])")
    act(Verb.TRAIN, "{train}; {work} out; {exercise}; {do} (any|some|a|no|physical|) (exercise|sport|sports|workout); {get} some exercise; {hit} the gym")
    act(Verb.LIFT, "{lift} [(weights|weight|iron)]; {pump} iron; {do} (weights|weight training|strength training)")
    fun sport(name: String, patterns: String) = say(Sense.Sport(name), patterns)
    sport(Sports.RUN, "run; runs; running (workout|workouts|session|sessions); jog; jogs")
    sport(Sports.TREADMILL, "treadmill; treadmill (run|runs|workout|workouts|session|sessions)")
    sport(Sports.TRAIL_RUN, "trail (run|runs|running)")
    act(Verb.RUN, "{run}; {jog}; {go} (for|on) a (run|jog); {go} (running|jogging)")
    sport(Sports.WALK, "walk; walks; walking (workout|workouts|session|sessions); stroll; strolls")
    act(Verb.WALK, "{go} (for|on) a walk")
    sport(Sports.RIDE, "ride; rides; (bike|bicycle|cycling|biking) (ride|rides|session|sessions|workout|workouts|trip|trips); bike; bicycle; cycling; biking")
    sport(Sports.INDOOR_RIDE, "spinning; spin (class|classes|session|sessions); (indoor|stationary) (bike|cycling|biking|ride|rides); exercise bike")
    act(Verb.RIDE, "{ride} [(my|a|the)] [(bike|bicycle)]; {cycle}; {bike}; {go} (for|on) a [bike] ride; {go} (cycling|biking)")
    sport(Sports.SWIM, "swim; swims; swimming; swimming (workout|workouts|session|sessions); pool; laps")
    act(Verb.SWIM, "{swim} [laps]; {go} (for a swim|swimming)")
    sport(Sports.STRENGTH, "gym [(session|sessions|workout|workouts|visit|visits)]; weights; weightlifting; (weight|strength|resistance) (training|workout|workouts|session|sessions|lifting); lifting (session|sessions|workout|workouts)")
    sport(Sports.FOOTBALL, "soccer; football; futsal; (soccer|football) (game|games|match|matches|practice)")
    sport(Sports.YOGA, "yoga; yoga (class|classes|session|sessions)")
    sport(Sports.HIKE, "hike; hikes; hiking; trek; treks; trekking; hiking (trip|trips); trail; trails")
    act(Verb.TRAIN, "{go} on a hike; {go} hiking")
    say(Sense.Fig(Figure.PACE), "pace; (minutes|min|time) per (km|kilometer|kilometre|mile); how fast")
    say(listOf(Sense.Fig(Figure.PACE), Sense.Of(Measure.KMH)), "speed; speeds")
    say(Sense.Of(Measure.HOURS), "time; duration; hour; hours; hrs; length")
    say(Sense.Of(Measure.MINUTES), "minute; minutes; min; mins")
    say(Sense.Of(Measure.KM), "km; kms; kilometer; kilometers; kilometre; kilometres; k")
    say(Sense.Of(Measure.MILES), "mile; miles; mi")
    say(Sense.Of(Measure.METERS), "meter; meters; metre; metres")
    say(Sense.Of(Measure.KG), "kilos; kilo; kg; kilograms; kgs")
    say(Sense.Of(Measure.POUNDS), "pounds; pound; lbs; lb")
    say(Sense.Of(Measure.LITERS), "liter; liters; litre; litres")
    say(Sense.Of(Measure.GLASSES), "glass; glasses; cup; cups")
    say(Sense.Of(Measure.OUNCES), "ounce; ounces; oz")
    say(Sense.Of(Measure.KCAL), "calories; calorie; kcal; cals")
    say(Sense.Of(Measure.GRAMS), "gram; grams")
    say(Sense.Of(Measure.TIMES), "times; occasions")
    say("(one|1) time") { Sense.Value(1.0, Measure.TIMES) }
    say(Sense.Of(Measure.DAYS), "day; date; in (a|one) [single] day; (in|on) the same day")
    say(Sense.Of(Measure.WEEKS), "in the same week")
    say(Sense.Of(Measure.MONTHS), "in the same month")
    say(Sense.Of(Measure.NIGHTS), "night; in (a|one) [single] night")
    say(Sense.Of(Measure.DAYS, many = true), "days; dates")
    say(Sense.Of(Measure.NIGHTS, many = true), "nights")
    for ((word, unit) in listOf("week" to Measure.WEEKS, "month" to Measure.MONTHS, "year" to Measure.YEARS)) {
        say(Sense.Of(unit), word)
        say(Sense.Of(unit, many = true), "${word}s")
    }
    say(Sense.Of(Measure.WEEKDAYS), "(day|days|night|nights) of the week; day of week; days of week")
    say(listOf(Cue.WHAT, Sense.Of(Measure.WEEKDAYS)), "(which|what|on which|on what) weekday")
    say(listOf(Sense.Sport(Sports.RUN), Sense.Value(21_097.5, Measure.METERS)), "half marathon; half marathons")
    say(listOf(Sense.Sport(Sports.RUN), Sense.Value(42_195.0, Measure.METERS)), "marathon; marathons")
    say(Sense.Days(Which.Workouts(null, there = false)), "[(on|during)] [my] (rest|recovery|non workout|non training) (days|day)")
    say(Sense.Days(Which.Workouts(null)), "[(on|during)] [my] (workout|training|exercise) (days|day)")
    for ((name, words) in listOf(Sports.STRENGTH to "gym|lifting|leg", Sports.RUN to "running|run", Sports.RIDE to "cycling|riding|bike", Sports.SWIM to "swimming|swim", Sports.FOOTBALL to "soccer|football")) {
        say(Sense.Days(Which.Workouts(name)), "[(on|during)] [my] ($words) (days|day)")
    }
}

private fun Lexicon.notes() {
    fun tag(key: String, patterns: String) = say(Sense.Tag(key), patterns)
    tag("alcohol", "alcohol; alcoholic (drink|drinks|beverage|beverages); drinks; drink; beer; beers; wine; wines; booze; liquor; whiskey; whisky; cocktail; cocktails; spirits; vodka; gin; hangover; hangovers; hungover; hung over; tipsy; {be} drunk; drinking alcohol")
    tag("caffeine", "(coffee|coffees|caffeine|espresso|espressos|latte|lattes|cappuccino|cappuccinos|energy drink|energy drinks) [(late|in the (afternoon|evening)|at night|after lunch|before bed|in the afternoon or evening|late in the day)]; late (coffee|coffees|caffeine); tea in the evening")
    tag(
        "late_workout",
        "({train}|{work} out|{exercise}|{run}|{lift}|{do} exercise) (late|at night|in the evening|before bed|late at night|late in the day|right before bed); (late|evening|nighttime|late night|night) (workout|workouts|training|exercise|run|runs|gym); " +
            "(workout|workouts|training|exercise|gym) (late|at night|in the evening|before bed|late at night)",
    )
    tag(
        "screen",
        "[({use}|{look} at|{watch}|{be} on|{scroll} on|{scroll}|{play} on)] [(my|the|a)] (phone|phones|screen|screens|tv|television|cellphone|smartphone|tablet) [(before (bed|sleep|bedtime|sleeping|going to sleep)|in bed|at night|late|late at night)]; screen time [(before bed|at night)]",
    )
    tag("travel", "travel; {travel}; trip; trips; traveling; away from home; (while|when i am|when) (away|on vacation|on the road)")
    say(Sense.Tag("travel", there = false), "at home")
    tag("illness", "sick; ill; illness; illnesses; [the] flu; [a] cold; colds; covid; unwell; under the weather; sickness")
    tag("shift_work", "(shift|night) work; [a] night (shift|shifts); shifts; shift; on call; graveyard shift; {work} (at night|nights|the night shift|night shifts|shifts|a night shift); (change|changes) of shift")
    tag("atypical", "(atypical|unusual|strange|odd) (night|nights)")
    tag("noise", "noise; noises; noisy; (loud|noisy) (night|nights)")
    tag("nap", "nap; naps; {nap}; {take} (a|an afternoon) nap; siesta; {sleep} (in|during) the afternoon")
    tag("stress", "(stressful|stressed) (day|days)")
}

private fun Lexicon.asking() {
    say(Cue.HOW_MUCH, "how (much|many); how (high|low|big|small|large); (number|amount|count) of; what (amount|number) of; (in|on|at|for|by) how (much|many)")
    say(listOf(Cue.HOW_MUCH, Cue.MORE), "how (much|many) more")
    say(listOf(Cue.HOW_MUCH, Sense.Of(Measure.HOURS)), "how long; how much time; for how long; how much of my time")
    say(listOf(Cue.HOW_MUCH, Sense.Of(Measure.KM)), "how far; how much distance; how much ground")
    say(listOf(Cue.WHAT, Cue.WHAT_DOES), "what; (in|on|at|for|by|to|with) what")
    say(Cue.WHAT, "which; (in|on|at|for|by|to|with) which; what (kind|sort|type) of; which of")
    say(Cue.WHAT_TIME, "[(at|by|around)] (what|which) (time|hour|times); how (late|early)")
    say(Cue.HOUR_OF_DAY, "[(at|in|during|around)] (what|which) (time|times|part|hour|hours|period|parts|moment) of [the] day; (time|times|part|hour|hours) of [the] day; (at|during) (what|which) (hour|hours|period)")
    say(Cue.WHEN, "when; when exactly; (on|at|in) what (date|point|moment)")
    say(Cue.IF, "when; if; whenever; every time [that]; each time [that]; any time [that]; in case; the times [that]; as; once")
    say(listOf(Cue.IF, Sense.Of(Measure.DAYS)), "[(on|in|during)] [(the|those|all|of|of the)] (days|day) (when|that|which|where|with|of|i|in which|on which|after) [i]")
    say(listOf(Cue.IF, Sense.Of(Measure.NIGHTS)), "[(on|in|during)] [(the|those|all|of|of the)] (nights|night) (when|that|which|where|with|i|in which|on which|after) [i]")
    say(listOf(Cue.WITHOUT, Sense.Of(Measure.DAYS)), "[(on|in|during)] [(the|those)] (days|day) (without|with no|free of|with zero)")
    say(listOf(Cue.WITHOUT, Sense.Of(Measure.NIGHTS)), "[(on|in|during)] [(the|those)] (nights|night) (without|with no|free of|with zero)")
    say(Cue.HOW, "how; how (well|good|bad|badly|poorly|healthy|is it that|come along); what (happened|is happening|is going on|is up|is wrong) (with|to); in what way; what about; in what (shape|state)")
    say(Cue.WHY, "why; how come; what [(is|was|are|were)] [the] (reason|reasons|cause|causes|explanation) [(of|for|that|behind|why)]; [(the|a)] (reason|reasons|cause|causes) (of|for|why|behind); what (caused|explains|made|is causing|is behind|is making)")
    say(listOf(Cue.HOW_LONG_AGO, Sense.Told(Tense.PAST)), "how long (since|ago|has it been since|has it been|is it since|ago was|ago did); how (many|much) (days|nights|weeks|months|years|time) (since|ago|has it been since|have passed since|has passed since|has gone by since)")
    say(Cue.HOW_LONG_AGO, "since when; [for] how long have i (been|gone|had|kept); [for] how many (days|nights|weeks|months) have i (been|gone); for how long now")
    say(Cue.HOW_OFTEN, "how (often|frequently|regularly); with what frequency; what is the frequency (of|with which); how many times on average")

    say(Cue.AVERAGE, "average; averages; avg; averaged; averaging; on average; in average; [(the|my)] average (of|for); mean value; the mean; my mean; average (amount|number|value|time|daily|nightly) [of]; (average|avg) (amount|number|time) spent")
    say(Cue.TOTAL, "total; totals; in total; altogether; all together; in all; combined; sum; sum of; summed; overall total; grand total; cumulative; total (number|amount) [of]; added up; add up; all told; all in all")
    say(listOf(Cue.TOTAL, Sense.Of(Measure.HOURS)), "total time [of]")
    say(Cue.MEDIAN, "median; median (value|of); the median (value|of)")
    say(
        Cue.SPREAD,
        "vary; varies; varied; varying; variation; variations; fluctuate; fluctuates; fluctuated; fluctuating; fluctuation; fluctuations; range; ranges; swing; swings; standard deviation; deviation; spread; oscillate; oscillates; differ; differs; stable; unstable; steady; " +
            "jump around; all over the place",
    )
    say(Cue.SHARE, "[(what|which|how much|in what|on what|for what)] (percentage|percent|proportion|share|fraction|portion|part|ratio|%) [(of|of the|of my|are|is|was)]; how much of; how many percent [of]; %; what part of")
    say(Cue.REGULAR, "consistent; consistently; regular; irregular; inconsistent; constant; [(at|around)] the same (time|times|hour) [(every|each) (day|night)]; erratic; on schedule")
    say(Cue.TREND, "trend; trends; trending; trajectory; direction; heading; headed")
    say(
        Cue.HISTORY,
        "history; evolution; chart; charts; graph; graphs; plot; plots; progress; progression; timeline; curve; over time; over the (days|weeks|months|years); through (time|the year|the month|the week); across (the year|the month|the week|time); " +
            "throughout (the year|the month|the week); table; list; list of; log of; breakdown; details; detail; stats; statistics; diary; record of",
    )
    say(Cue.NORMAL, "normal; typical; usual; standard; baseline; expected; within (normal|range|the normal range|normal range|the usual range); in [the] normal range; normal (for me|for my body); ordinary; common for me")
    say(Cue.USUALLY, "usually; normally; typically; generally; in general; ordinarily; as a rule; most of the time; on a (normal|typical|usual|regular|average) (day|night|week); (tend|tends) to; mostly; always; most (days|nights); usual; habitually; regularly; often")
    say(Cue.ENOUGH, "enough; sufficient; sufficiently; adequate; adequately; properly; the (recommended|right|ideal) amount [of]; as (much|many|long) as i should; plenty [of]")
    say(Cue.GOOD, "good; well; great; fine; ok; okay; healthy; excellent; alright; all right; in order; nice; nicely; decent; solid; under control; controlled; balanced; optimal; satisfactory; on track; awesome; amazing; better than $USUAL; soundly")
    say(Cue.BAD, "bad; badly; poor; poorly; terrible; terribly; awful; awfully; horrible; horribly; unhealthy; worrying; concerning; off; lousy; rough; crappy; worse than $USUAL; weak; not (great|good|well|ok|okay|healthy|enough); a mess")
    say(
        Cue.HIGH,
        "high; elevated; raised; too (high|fast|big|heavy); (above|over|higher than|more than|greater than|longer than|later than|faster than|bigger than|beyond) [(my|the)] $USUAL; (higher|more|longer|later|faster) than (usual|normal|average|it should be|i should); above-average; racing; " +
            "unusually high",
    )
    say(
        Cue.LOW,
        "low; reduced; too (low|slow|light|small); (below|under|lower than|less than|fewer than|shorter than|earlier than|slower than|smaller than) [(my|the)] $USUAL; (lower|less|fewer|shorter|earlier|slower) than (usual|normal|average|it should be|i should); " +
            "unusually low",
    )
    say(Cue.MUCH, "much; many; a lot [of]; lots [of]; too (much|many|long); a (great|good) deal [of]; loads of; tons of; heavily; so (much|many); very; really; quite; pretty; so; too; extremely; deeply; super; long")
    say(Cue.LITTLE, "little; few; a (little|few|bit); too (little|few|short); barely; hardly; not (enough|much|many|long|a lot); insufficient; insufficiently; so (little|few); very (little|few); scarcely; short; briefly")
    say(Cue.LATE, "late; too late; very late; so late; really late; late at night")
    say(Cue.EARLY, "early; too early; very early; so early; really early")
    say(Cue.NEED, "(should|must|shall) (i|we|my|the|it|one) [be]; should; ought to; {need}; {need} to [get]; {be} supposed to; recommended; recommendation; ideal; required; requirement; necessary; (do i|i) have to; optimal amount of; is needed")
    say(listOf(Sense.Thing("active"), Cue.NEED), "how (much|often|long|many minutes|many hours) (should i|do i need to|must i|do i have to) (exercise|work out|train|move|be active); how much (exercise|activity) (should i get|do i need|should i do|is enough)")
    say(Cue.EVER, "ever; in my [whole|entire] life; at any point; at some point; yet; already; before now; so far ever; never ever")
    say(
        Cue.ALL_OF_IT,
        "health; my health; health (summary|overview|report|assessment|evaluation); [(give me|show me)] [(a|an|the|my)] (summary|overview|recap|report|rundown|digest|snapshot|wrap up|review|roundup|assessment|evaluation) [(of|for|about|on)] [(my|the)] [health]; (overall|general) (health|condition|state|picture); my body; everything; my (data|numbers|metrics|stats|vitals); " +
            "vitals; wellbeing; well being; wellness; all [of] my (data|numbers|metrics|stats); summarize; summarise; sum up; highlights; what (stands|stood) out",
    )
    say(listOf(Cue.ALL_OF_IT, Sense.Of(Measure.DAYS)), "my day")
    say(listOf(Cue.ALL_OF_IT, Sense.Of(Measure.DAYS, many = true)), "my days")
    say("weekly (report|summary|recap|overview|review|digest)") { listOf(Cue.ALL_OF_IT, Sense.Time(calendar.last(7, Grain.DAY)!!)) }
    say("monthly (report|summary|recap|overview|review|digest)") { listOf(Cue.ALL_OF_IT, Sense.Time(calendar.last(1, Grain.MONTH)!!)) }
    say(Cue.AT_NIGHT, "at night; overnight; during the night; in the night; in the middle of the night; through the night; $ASLEEP; while in bed; at bedtime; nightly; nighttime; by night; throughout the night")
    say(Cue.BY_DAY, "in the (morning|afternoon|evening|daytime|mornings|afternoons|evenings); during the (day|daytime|morning|afternoon|evening); daytime; by day; mornings; afternoons; evenings; morning; afternoon; evening; while (awake|i am awake); when (awake|i am awake); around noon; at noon")
    for (part in HomePressure.Part.entries) part.name.lowercase().let { say(Sense.At(part), "[(in|during) the] ($it|${it}s)") }
    say(Sense.At(HomePressure.Part.EVENING), "at night; nights; by night")

    say(Sense.Per(Grain.DAY), "(a|per|in a|in one) (day|night); daily; nightly; per (24 hours); all (day|night) long; day to day; (on|in) any given (day|night)")
    say(Sense.Per(Grain.WEEK), "(a|per) week; weekly; in a (normal|typical|regular|usual) week; in any given week")
    say(Sense.Per(Grain.MONTH), "(a|per) month; monthly; in a (normal|typical|regular|usual) month")
    say(Sense.Per(Grain.YEAR), "(a|per) year; yearly; annually; annual; per annum")
    say(listOf(Cue.EACH, Sense.Per(Grain.DAY)), "[each and] every [single] (day|night); everyday")
    say(listOf(Cue.EACH, Sense.Per(Grain.WEEK)), "[each and] every [single] week")
    say(listOf(Cue.EACH, Sense.Per(Grain.MONTH)), "[each and] every [single] month")
    say(listOf(Cue.EACH, Sense.Per(Grain.YEAR)), "[each and] every [single] year")
    say(Sense.Per(Grain.WORKOUT), "(per|each|every) (workout|run|ride|walk|session|swim|hike|training|exercise|training session); in (each|every) (workout|run|ride|walk|session); per training session")
    say(listOf(Sense.Per(Grain.DAY, each = true), Sense.Per(Grain.DAY)), "[(for|on|in)] each (day|night|of (those|the|these) (days|nights))")
    say(Sense.Per(Grain.DAY, each = true), "by (day|night|date); day (by|after) day; night (by|after) night; per day basis; for every (day|night); broken down by (day|night); grouped by (day|night); split by (day|night); day wise")
    say(Sense.Per(Grain.WEEK, each = true), "[(for|in)] each week; by week; week (by|after|over) week; for every week; broken down by week; grouped by week; split by week")
    say(Sense.Per(Grain.MONTH, each = true), "[(for|in)] each month; by month; month (by|after|over) month; for every month; broken down by month; grouped by month; split by month")
    say(Sense.Per(Grain.YEAR, each = true), "[(for|in)] each year; by year; year (by|after|over) year; for every year; broken down by year")
    say(
        Sense.Per(Grain.WEEKDAY, each = true),
        "(by|per|for each|on each|each|for every|every|across|depending on|according to) [the] (day|days) of [the] week; by weekday; per weekday; for each weekday; by [the] days of [the] week; broken down by (weekday|day of the week); across the weekdays",
    )
}

private fun Lexicon.comparing() {
    say(Cue.MORE, "+; more; (much|a lot|way|far|even|any|slightly|a bit|a little) more; higher; (much|a lot|way|even|any|slightly) higher; greater; bigger; heavier; larger; stronger; extra; additional; deeper")
    say(listOf(Cue.MORE, Sense.Of(Measure.HOURS)), "more time")
    say(listOf(Cue.LESS, Sense.Of(Measure.HOURS)), "less time")
    say(Cue.LESS, "less; fewer; (much|a lot|way|far|even|any|slightly|a bit|a little) (less|fewer); (much|a lot|way|even|any|slightly) lower; smaller; lighter; weaker; lower")
    say(Cue.BETTER, "better; (much|a lot|way|even|any|slightly|far|a bit|a little) better; healthier")
    say(Cue.WORSE, "worse; (much|a lot|way|even|any|slightly|far|a bit|a little) worse; unhealthier")
    say(listOf(Cue.OF_ALL, Cue.MORE), "most; the most; the greatest (number|amount) of; more than (ever|any other (day|night|week|month|time))")
    say(listOf(Cue.OF_ALL, Cue.LESS), "least; the least; fewest; the fewest; the (smallest|lowest) (number|amount) of; less than (ever|any other (day|night|week|month|time))")
    say(listOf(Cue.OF_ALL, Cue.BETTER), "best; the best; my best; healthiest; personal best; pb; most (restful|restorative|successful); nicest; greatest")
    say(listOf(Cue.OF_ALL, Cue.WORSE), "worst; the worst; my worst; unhealthiest; poorest; roughest")
    say(listOf(Cue.OF_ALL, Cue.GREATEST), "highest; the highest; biggest; largest; heaviest; maximum; max; peak; peaks; peaked; top; [(the|my)] record high; all time high; deepest; strongest; high point; steepest")
    say(listOf(Cue.OF_ALL, Cue.SMALLEST), "lowest; the lowest; smallest; lightest; minimum; min; bottom; [(the|my)] record low; all time low; weakest; low point; bottomed out")
    say(listOf(Cue.OF_ALL, Cue.GREATEST, Cue.HARD), "[the] (hardest|toughest); [the] most (intense|demanding|strenuous|exhausting)")
    say(listOf(Cue.OF_ALL, Cue.SMALLEST, Cue.HARD), "[the] easiest; [the] least (intense|demanding|strenuous|exhausting)")
    say(listOf(Cue.MORE, Cue.HARD), "harder; tougher; more (intense|demanding|strenuous|exhausting)")
    say(listOf(Cue.LESS, Cue.HARD), "easier; less (intense|demanding|strenuous|exhausting)")
    say(listOf(Cue.HOW_MUCH, Cue.HARD), "how (hard|intense|tough|demanding|strenuous)")
    say(listOf(Cue.OF_ALL, Cue.LATER), "[(the|my)] latest")
    say(listOf(Cue.OF_ALL, Cue.EARLIER), "[(the|my)] earliest")
    say(Cue.LATER, "later; (much|a lot|way|even|any|slightly|a bit|a little) later")
    say(Cue.EARLIER, "earlier; sooner; (much|a lot|way|even|any|slightly|a bit|a little) (earlier|sooner)")
    say(listOf(Cue.OF_ALL, Cue.LONGEST, Cue.MORE), "longest; the longest; furthest; farthest; the (furthest|farthest); the most time; longest (time|duration|distance)")
    say(listOf(Cue.OF_ALL, Cue.SHORTEST, Cue.LESS), "shortest; the shortest; the least time; shortest (time|duration|distance)")
    say(Cue.MORE, "longer; (much|a lot|way|even|any|slightly|a bit|a little) longer; further; farther")
    say(Cue.LESS, "shorter; (much|a lot|way|even|any|slightly|a bit|a little) shorter")
    say(Cue.FASTEST, "faster; quicker; (much|a lot|way|even|any|slightly|a bit|a little) (faster|quicker)")
    say(listOf(Cue.OF_ALL, Cue.FASTEST), "fastest; the fastest; quickest; the quickest; best (time|times|pace|speed); top speed")
    say(Cue.SLOWEST, "slower; (much|a lot|way|even|any|slightly|a bit|a little) slower")
    say(listOf(Cue.OF_ALL, Cue.SLOWEST), "slowest; the slowest; worst (time|pace)")
    say(Cue.RECORD, "record; records; personal (record|records|bests); pr; prs; all time (record|best|records); best ever")

    say(Cue.UP, "increase; increases; increased; increasing; rising; rises; risen; rose; {go} up; {climb}; {grow}; raise; raises; raised; raising; (trending|heading|creeping|moving|shooting) (up|upward|upwards); spike; spikes; spiked; spiking; {get} (higher|bigger|heavier); boost; boosts; boosted; boosting; on the rise; elevate; elevates; jump; jumped; jumps")
    say(Cue.DOWN, "decrease; decreases; decreased; decreasing; drop; drops; dropped; dropping; {fall}; {go} down; {come} down; reduce; reduces; reduced; reducing; lower; lowers; lowered; lowering; decline; declines; declined; declining; (trending|heading|creeping|moving) (down|downward|downwards); shrinking; shrunk; {get} (lower|smaller|lighter); dip; dips; dipped; dipping; diminish; diminishes; diminished; crash; crashed; plummeted; tanked")
    say(
        Cue.GUIDE,
        "what (should|can|must) i do [(today|now)] [to (be|get|stay|keep) [more] (healthy|healthier|well)]; what do you (recommend|suggest|advise); how (do|can|should) i (be|get|stay|keep) [more] (healthy|healthier|well); " +
            "[(give me|any)] [(a|some)] (tip|tips|advice|suggestion|suggestions|guidance) [(for today|about health)]; guide me",
    )
    say(Cue.IMPROVES, "improve; improves; improved; improving; improvement; improvements; {get} [(any|much|a lot|way|slightly|even)] better; {become} better; enhance; enhances; enhanced; optimize")
    say(Cue.WORSENS, "worsen; worsens; worsened; worsening; {get} [(any|much|a lot|way|slightly|even)] worse; {become} worse; deteriorate; deteriorates; deteriorated; deteriorating")
    say(Cue.CHANGES, "change; changes; changed; changing; different; differently; {shift}")

    say(
        Cue.THAN,
        "than; than (in|on|at|during|for|over|the|my|i did|i did in|i did on|it was|it was in); compared (to|with|against) [(the|my|in|on)]; in comparison (to|with); as opposed to; relative to; against; rather than; instead of; " +
            "as (much|many|long|well|good) as [(in|on|the|i did|i did in)]; next to; over that of",
    )
    say(listOf(Cue.THAN, Cue.VERSUS), "versus; vs; v")
    say(Cue.COMPARE, "compare; compares; comparing; compared; comparison [(of|between)]; difference [(between|in|of|from)]; differences [(between|in|of)]; contrast; side by side; stack up; stacks up; hold up")
    say(Cue.OR, "or; or (in|on|at|during|the)")
    say(Cue.AND, "and; also; plus; as well as; along with; &")
    say(listOf(Cue.AND, Cue.HOW), "(what|how) about; (and|but|or) (what|how) about; how about")
    say(Cue.NOT, "not; no; {miss}; {skip}; without; zero; {fail} to")
    say(listOf(Cue.NOT, Cue.EVER), "never; not ever; not once; not even once")
    say(Cue.THE_ONE_BEFORE, "[the] (previous|prior|preceding) one; [the] one before [that]; the previous; previous; prior; [the] last one before; the time before")
    say(Cue.THAN_BEFORE, "(than|compared to|compared with|like) (before|in the past|it used to [be]|i used to [be]|used to|previously|earlier); used to; before; as before; in the past")
    say(Cue.OR_MORE, "or (more|above|higher|over|longer|better|greater|later|up|beyond); and (above|over|up); at minimum; plus")
    say(Cue.OR_LESS, "or (less|fewer|below|under|lower|shorter|earlier); and (below|under); at maximum; max; tops")

    fun than(than: Than, patterns: String) = say(Sense.Compare(than), patterns)
    say(listOf(Sense.Compare(Than.MORE), Cue.LEVEL), "above")
    say(listOf(Sense.Compare(Than.LESS), Cue.LEVEL), "below")
    than(Than.MORE, "(more|higher|greater|bigger|longer|faster|larger|heavier|further) than; (over|beyond|exceeding|past|upwards of|in excess of|north of); >")
    than(Than.AT_LEAST, "at least; no (less|fewer|lower) than; not (less|fewer) than; a minimum of; minimum of; min; from; ≥; >=; as (much|many) as")
    than(Than.LESS, "(less|fewer|lower|smaller|shorter|slower|lighter) than; (under|beneath|short of|south of); <")
    than(Than.AT_MOST, "at most; no (more|greater|higher|longer) than; not more than; up to; a maximum of; maximum of; ≤; <=; at the most; within")
    // "Better than last month" is not about a number.
    say(Sense.Value(2.0, Measure.TIMES), "twice")
    say(listOf(Sense.Compare(Than.MORE), Sense.Value(1.0)), "more than one")
    say(listOf(Sense.Compare(Than.AT_LEAST), Sense.Value(1.0)), "at least one")
    say(listOf(Sense.Compare(Than.MORE), Sense.Value(1.0, Measure.TIMES)), "more than once")
    say(listOf(Sense.Compare(Than.AT_LEAST), Sense.Value(1.0, Measure.TIMES)), "at least once")
    say("(only|just) @value") { listOf(Sense.Compare(Than.AT_MOST), at<Sense.Value>(0)) }
    say(listOf(Cue.BETTER, Cue.WHAT_TIME), "[(the|a)] best time [of [the] day] to")
    say("better than @value") { listOf(Sense.Compare(Than.MORE), at<Sense.Value>(0)) }
    say("worse than @value") { listOf(Sense.Compare(Than.LESS), at<Sense.Value>(0)) }
    say("(a full|a good|a solid|a whole) @value") { at<Sense.Value>(0) }
    say("({exceed}|{pass}|{beat}|{surpass}|{top}|{break}) [(the|my|a)]; ({go}|{get}|{be}|{stay}|{rise}|{jump}) (over|above|past|beyond) [(the|my)]") { listOf(Cue.REACHES, Sense.Compare(Than.MORE), Sense.Told(tense)) }
    say("({hit}|{reach}|{meet}|{achieve}|{complete}|{accomplish}|{cross}|{crush}|{close}|{fulfil}|{fulfill}|{attain}|{manage}) [(the|my|a)]; {get} (to|up to) [(the|my)]") {
        listOf(Cue.REACHES, Sense.Compare(Than.AT_LEAST), Sense.Told(tense))
    }
    say("({fall}|{be}|{go}|{drop}|{stay}|{get}|{dip}) (below|under|short of) [(the|my)]") { listOf(Sense.Compare(Than.LESS), Sense.Told(tense)) }
    say("between [the] @value and [the] @value; from @value to @value; @value (to|through) @value") { Sense.Between(at(0), at(1)) }
    say("between @clock and @clock; from @clock (to|until|till) @clock") { Sense.Between(at(0), at(1)) }
    say(Sense.Side(true), "after; past; later than; (starting|beginning) at; from; since")
    say(Sense.Side(false), "before; earlier than; until; till; prior to; sooner than; no later than; not later than; up to")

    say(Cue.GOAL, "[(my|the|a)] [(daily|own|weekly)] (goal|target|objective|aim) [(of|for|in)]")
    say(listOf(Cue.GOAL, Cue.GOALS), "[(my|the|all [of] my|all)] [(daily|own|weekly)] (goals|targets|objectives|aims) [(of|for|in)]; [(my|the)] rings")
    say(
        Cue.MISSING,
        "left; remaining; remain; remains; to go; left to go; missing; still (need|needed); lacking; away from; short of; how (far|close) (am i|are we|was i|off am i|away am i) (from|to|off); until i (hit|reach|meet|get to); " +
            "(need|needed) to (hit|reach|meet|get to|complete|achieve|close); (need|needed) for; more to (hit|reach|meet|get to|complete); (before|till) i (hit|reach|meet|get to); more (steps|minutes|calories|hours) to (hit|reach|meet)",
    )
    say(
        Cue.IN_A_ROW,
        "in a row; consecutive; consecutively; straight; back to back; in succession; successive; [(current|longest|my|best|the longest|my longest|my current)] (streak|streaks) [(of|for|with)]; (day|days|night) (streak|streaks); without (a break|missing [a day]|fail|interruption); unbroken; run of",
    )
    say(listOf(Cue.IN_A_ROW, Sense.Of(Measure.DAYS)), "(days|day) running")
    say(listOf(Cue.IN_A_ROW, Sense.Of(Measure.NIGHTS)), "(nights|night) running")
    say(Cue.LAST_TIME, "[(the|my)] (last|latest|most recent) (time|occasion) [(that|when|i|that i|when i)]; [the] last (day|night|date) (i|that i|when i|on which i); when last; last ever")
    say(Cue.FIRST_TIME, "[(the|my)] first (time|occasion) [(that|when|i|that i|when i)]; [the] first (day|night|date) (i|that i|when i|on which i); [(the|my)] first; first ever; originally")
    say(listOf(Cue.LAST_ONE, Cue.LAST_TIME), "[(the|my)] last; [(the|my)] last one")
    say(Cue.LAST_ONE, "[(the|my)] (latest|current|most recent|newest) [(one|value|reading|measurement|figure|number)]; present; recent; [(the|my)] last (value|reading|measurement|figure|number|recorded|known); right this moment")
}

private fun Lexicon.causing() {
    say(
        Cue.AFFECTS,
        "affect; affects; affected; affecting; influence; influences; influenced; influencing; influence (of|on); impact; impacts; impacted; impacting; impact (of|on); effect; effects; (effect|effects) (of|on|that|does); hurt; hurts; hurting; harm; harms; harming; harmed; " +
            "help; helps; helped; helping; benefit; benefits; benefited; disrupt; disrupts; disrupted; disrupting; disturb; disturbs; disturbed; disturbing; (mess|messes|messed|messing) (with|up); (interfere|interferes|interfered|interfering) with; ruin; ruins; ruined; ruining; " +
            "{make} a difference [(to|in|for)]; (matter|matters) (for|to); (good|bad|great|terrible|beneficial|harmful|better|worse|useful) for; (play|plays) [(a|any)] (role|part) in; cause; causes; causing; {have} [(a|an|any)] [(big|real|bad|good|negative|positive)] (effect|impact|influence|bearing) [(on|of)]; " +
            "{do} (to|for); sabotage; sabotages; kill; kills; killing; support; supports; drive; drives; driving; trigger; triggers; determine; determines",
    )
    say(Cue.AFFECTED_BY, "(depend|depends|depending) (on|upon); {be} [(being|negatively|positively)] (affected|influenced|impacted|hurt|helped|driven|disturbed|ruined|disrupted) by; because of; due to; thanks to; as a result of; caused by; {respond} to; {react} to; linked to the")
    say(
        Cue.RELATION,
        "(relationship|relation|correlation|connection|link|association|relationships|correlations|links) [(between|of|with|to)]; (correlate|correlates|correlated|associated|related|linked|connected|tied) [(with|to)]; {go} (together|hand in hand); (anything|something|a lot) to do with; track together; related",
    )
    say(Cue.MAKES, "{make} (me|my); (help|helps|helped|helping) me [to]; (let|lets) me; {keep} (me|my); {cause} (me|my) [to]; {leave} me; {get} me; {allow} me to; {stop} me from; {prevent} me from; {give} me (a|better|worse|more|less)")
    say(
        Cue.WHAT_AFFECTS,
        "(which|what) [(of my|are the|are my|other|kinds of|is the|were the)] (habits|habit|factors|factor|things|thing|behaviors|behavior|behaviours|choices|activities|variables|triggers) [that]; (factors|habits|reasons|causes|triggers|behaviors|behaviours|things) [that]; " +
            "what (can|could|should|do|must|would|might) i (do|change|try|avoid|stop|fix|improve) [(to|so that i|in order to|for)]; what (do i|should i|can i) do (to|for)",
    )
    say(
        listOf(Cue.WHAT_AFFECTS, Cue.IMPROVES),
        "how (can|could|do|should|would|might) i (improve|increase|raise|boost|lower|reduce|decrease|fix|optimize|better|bring down|get better|get a better|get more|get); how to (improve|increase|raise|boost|lower|reduce|decrease|fix|optimize|bring down|get|get better|get more); " +
            "(tips|tip|suggestions|suggestion|advice|ideas|recommendations|ways) (to|for|on) [(improve|improving|increase|increasing|raise|boost|lower|lowering|reduce|reducing|better|get|getting)]",
    )
    say(listOf(Cue.WHAT_AFFECTS, Cue.HOW), "how (can|could|should|would|might) i; how to; (tips|suggestions|advice) (for|on)")
    say(Cue.WITH, "with; with (or|and) without; together with; along with; under the influence of; on")
    say(Cue.WITHOUT, "without; w o; without (or|and) with; with no; in the absence of; when not; if not; {do} not; when i (do not|am not|did not|have not|have no); if i (do not|did not)")
    say(Cue.AFTER, "after; following; the (day|night|morning) after; the next (day|night|morning) after; right after; soon after")
    say(Cue.THE_MORE, "the (more|less|later|earlier|longer|better|worse|fewer|harder) i; the more; the less")
}

private fun Lexicon.refusing() {
    fun illness(about: String?, patterns: String, measured: Boolean = false) = say(Sense.Illness(about, measured), patterns)
    illness("cpap_events", "[(obstructive|central)] [sleep] (apnea|apnoea); osa", measured = true)
    illness("sleep", "insomnia; insomniac; narcolepsy; narcoleptic; [a] sleep (disorder|disorders|disease|problem); bruxism; sleepwalking; restless leg [syndrome]; restless legs [syndrome]")
    illness(
        "resting_hr",
        "arrhythmia; arrhythmias; [atrial] fibrillation; afib; a fib; tachycardia; bradycardia; heart (attack|attacks|failure|disease|problem|problems|condition|conditions|issue|issues|murmur); cardiac (arrest|problem|problems|disease|condition|issue); stroke; irregular (heartbeat|heart beat|heart rate|heart rhythm|rhythm|pulse); palpitations",
    )
    illness("pressure", "hypertension; hypertensive; hypotension; hypotensive; pre hypertension; prehypertension", measured = true)
    illness("glucose", "diabetes; diabetic; prediabetes; prediabetic; pre diabetes; pre diabetic; hypoglycemia; hyperglycemia; hypoglycemic; insulin resistance; insulin resistant", measured = true)
    illness("stress", "anxiety; depression; burnout; burned out; burnt out; burning out; panic (attack|attacks|disorder); anxious; depressed; adhd; ptsd")
    illness(null, "anemia; anemic; cancer; thyroid; pneumonia; asthma; asthmatic; migraine; migraines; cholesterol; lyme; infection; pregnant; pregnancy; menopause; dementia; alzheimers; parkinsons; epilepsy; overtraining syndrome; overtrained")
    say(listOf(Cue.HAVE, Sense.Filler(Tense.IS)), "do i have; have i got; am i at risk [(of|for)]; at risk [(of|for)]; risk of; (signs|sign|symptoms|symptom|indications|indication) of; could i have; might i have; do you think i have; am i having; suffer from; suffering from; diagnose; diagnosed [with]; i have; am i")
    say(
        Sense.No(Why.ADVICE),
        "(should|can|could|may|do) i (take|start|stop|keep taking|need|need to take|stop taking|skip|double|increase|reduce|change|start taking|use) [(a|an|any|my|some|the|more|less)] (medicine|medicines|medication|medications|meds|pill|pills|melatonin|supplement|supplements|magnesium|dose|dosage|insulin|ambien|drug|drugs|vitamins|sedative|sedatives|creatine|ibuprofen|aspirin); " +
            "(which|what|what is the best|the best) (medicine|medication|pill|pills|supplement|supplements|dose|drug|diet|vitamins) [(should i take|is best|can i take|to take|for)]; medicine; medicines; medication; medications; meds; melatonin; supplement; supplements; pill; pills; " +
            "(should|must|do) i (see|call|go to|visit|need|need to see|consult|talk to|need to go to|go see) (a|the|my) (doctor|physician|cardiologist|hospital|specialist|er|emergency room|therapist|nurse|gp)",
    )
}

private fun Lexicon.fillers() {
    say(
        Sense.Filler(),
        "the; a; an; of; out of; in; on; at; to; for; from; by; into; onto; per; my; mine; me; myself; i; we; our; us; you; your; yours; he; she; his; her; their; they; them; its; there; these; those; such; own; " +
            "so; just; only; even; actually; really; exactly; approximately; about; around; roughly; almost; nearly; still; too; then; here; now; also; but; though; although; however; else; other; another; any; some; all; every; each; both; either; same; " +
            "please; thanks; thank you; thx; pls; plz; hi; hey; hello; so far; to date; as of now; as of today; until now; up to now; till now; " +
            "be; been; being; have; has; having; would; could; can; might; may; must; shall; " +
            "tell; tell me; show; show me; give; give me; display; get me; find; find me; look up; look at; let me (know|see); check; calculate; compute; work out for me; pull up; bring up; list; report; see; view; know; say; explain; explain to me; describe; " +
            "(can|could|will|would) you [please] [(tell|show|give) me]; i (want|would like|need|wish|am trying) to (know|see|understand|check|find out|learn); i am (wondering|curious) [(if|about|how|what)]; i wonder [(if|how|what)]; do you know; any idea; wondering; curious; " +
            "think; do you think; would you say; seem; seems; seemed; look; looks; looked; looking; appear; appears; feel; feels; feeling; keep; kept; " +
            "value; values; level; levels; number; numbers; amount; amounts; rate; rates; reading; readings; measurement; measurements; result; results; data; figure; figures; count; entry; entries; info; information; metric; metrics; stat; score of; index; ms; milliseconds; millis; mmhg; mm hg; " +
            "during; throughout; while; within; through; across; spent; worth; long; period; single; whole; full; entire; particular; specific; certain; individual; myself; person; people; someone; body; band; watch; wristband; bracelet; tracker; app; phone app; " +
            "one; ones; (the|which|this|that|what) one; kind of; sort of; like; because; since; as; in terms of; when it comes to; regarding; concerning; with respect to; with regard to; as far as; go; going; come; comes; coming; came; set; happen; happens; happening",
    )
    say(listOf(Sense.Filler(), Cue.THIS), "it; that; this")
    say(Sense.Filler(Tense.IS), "is; are; am; is it; is there; are there; there is; there are; is that; is this; (is|are|am i) (getting|becoming|being); get; gets; getting; {become}; {stay}")
    say(Sense.Filler(Tense.PRESENT), "do; does; do i; does my; does it; does the; do we; do my")
    say(Sense.Filler(Tense.PAST), "did; was; were; had; did i; was i; were my; was my; was there; were there; was it; did it; did my; done; got; gotten; got to; went; gone; happened; occurred; recorded; logged; measured; registered; tracked; managed; ended up; turned out; took; taken; made; put; came out; spent; achieved; earned; clocked")
    say(Sense.Filler(), "take; taking; takes; make; makes; making; doing; put in; putting; play; plays; played; playing; log; logging; record in; track; tracking; earn; clock; average out at; total up")
    say("{spend}") { Sense.Filler(tense) }
    say("{have} i; have been; has been; (has|have) (my|it|the)") { Sense.Filler() }
}

/** Words that come between somebody and what they do: "do I usually sleep". */
private val ADVERBS = setOf("usually", "normally", "typically", "generally", "often", "ever", "never", "not", "actually", "really", "just", "only", "still", "always", "even", "already", "mostly", "mainly", "also", "last", "first", "currently", "regularly")

/** After these a word is what somebody does, and after any other one it is a thing: "I sleep", "to run", "helps me sleep", but "my sleep" and "a run". */
private val DOERS = setOf("i", "we", "to", "me", "should", "can", "could", "must", "or", "you", "they")
private val AROUND = setOf("around", "about", "approximately")
private val UNTIL = setOf("until", "till", "til", "past")
private val BY_CLOCK = setOf(Verb.WAKE, Verb.GO_TO_BED, Verb.FALL_ASLEEP)
private val HOW_LONG = setOf("far", "long", "fast", "much", "many")

/** The days that go by the name of what was done or noted on them. */
private val Chunk.named: Which? get() = the<Sense.Sport>()?.name?.let { Which.Workouts(it) } ?: the<Sense.Tag>()?.let { Which.Tag(it.key, it.there) }

/** Tells apart the words that are written alike. */
internal fun settleEnglish(words: List<Token>, chunks: List<Chunk>) {
    fun Chunk.said(): String = words.subList(from, to).joinToString(" ") { it.word }
    val clock = chunks.any { it.the<Sense.Clock>() != null || Cue.WHAT_TIME in it || Cue.LATE in it || Cue.EARLY in it }
    val present = words.any { it.word == "do" || it.word == "does" }
    val workouts = chunks.any { it.the<Sense.Sport>() != null || it.the<Sense.Act>()?.verb in setOf(Verb.RUN, Verb.RIDE, Verb.SWIM, Verb.TRAIN, Verb.LIFT) || it.the<Sense.Fig>() != null }
    for ((i, chunk) in chunks.withIndex()) {
        val said = chunk.said()
        val last = words.take(chunk.from).lastOrNull { it.word !in ADVERBS }?.word
        val next = words.getOrNull(chunk.to)?.word
        val after = chunks.drop(i + 1).firstOrNull { !it.filler }
        val front = words.getOrNull(chunk.from - 1)?.word
        // "At 7", and "around 7" where somebody wakes up or goes to bed.
        if (front == "at" || front in AROUND && chunks.any { it.the<Sense.Act>()?.verb in BY_CLOCK || it.the<Sense.Thing>()?.key in setOf("bedtime", "wake") }) atClock(chunks, i)
        if (next == "of" || next == "out") ofThem(chunks, i)
        // "Did I sleep in", "slept until 10", "slept past 9".
        if (chunk.the<Sense.Act>()?.verb == Verb.SLEEP && last in DOERS) {
            val inBed = next == "in" && words.getOrNull(chunk.to + 1)?.word.let { it == null || it in UNTIL || it in setOf("on", "today", "yesterday", "this") }
            val until = chunks.drop(i + 1).take(2).firstOrNull { words[it.from].word in UNTIL }
            val clock = chunks.firstOrNull { it.from == until?.to && it.the<Sense.Clock>() != null }
            if (clock != null) if (words[until!!.from].word == "past") wokeUp(chunk, null, null) else wokeUp(chunk, until, clock)
            if (clock == null && inBed) wokeUp(chunk, null, null).also { chunk.means(*chunk.senses.toTypedArray(), Cue.LATE) }
        }
        // "Dropped to 80 kilos".
        if (chunk.values.isNotEmpty() && front == "to") chunk.means(*chunk.senses.toTypedArray(), Cue.LEVEL)
        when {
            // "Which activity burns the most", but "my activity" is about minutes.
            said == "activity" && last in setOf("which", "what") -> chunk.means(Sense.Sport(null), Sense.Of(Measure.SPORTS))
            // "What activities did I do", but "what activities help me sleep".
            Cue.WHAT_AFFECTS in chunk && said.endsWith("activities") && next in setOf("did", "have", "do") -> chunk.means(Cue.WHAT, Sense.Sport(null), Sense.Of(Measure.SPORTS, many = true))
            // "Ok, how did I sleep?"
            chunk.from == 0 && (said == "ok" || said == "okay") -> chunk.means(Sense.Filler())
            // A day that was hard is one that took much of the heart.
            Cue.HARD in chunk && !workouts -> chunk.means(*(chunk.senses - Cue.HARD + Sense.Thing("effort")).toTypedArray())
            // "When did I last run", "my last run", "how long do my runs last".
            Cue.LAST_ONE in chunk && Cue.LAST_TIME in chunk -> when {
                words.getOrNull(chunk.from - 1)?.word in setOf("i", "we") -> chunk.means(Cue.LAST_TIME)
                after == null && words.any { it.word in HOW_LONG } -> chunk.means(Sense.Filler())
                else -> chunk.means(Cue.LAST_ONE)
            }
            // "My latest bedtime" is the one that was so late, "my latest workout" the last one.
            Cue.LAST_ONE in chunk && Cue.LATER in chunk -> if (chunks.any { it.the<Sense.Thing>()?.key in setOf("bedtime", "wake") || it.the<Sense.Act>()?.verb in setOf(Verb.GO_TO_BED, Verb.FALL_ASLEEP, Verb.WAKE) }) chunk.means(Cue.OF_ALL, Cue.LATER) else chunk.means(Cue.LAST_ONE)
            // "Does alcohol lower my HRV", "is it lower when I drink".
            said == "lower" -> chunk.means(if (next in setOf("my", "the", "your")) Cue.DOWN else Cue.LESS)
            // "Top 5 nights" are the best of them, "top 3 days with the most steps" those with the most.
            said == "top" -> chunk.means(*if (chunks.any { it != chunk && it.any(Cue.MORE, *Cue.RANKING) }) arrayOf(Sense.Filler()) else if (chunks.any { it.the<Sense.Value>() != null }) arrayOf(Cue.OF_ALL, Cue.BETTER) else arrayOf(Cue.OF_ALL, Cue.GREATEST))
            // "On tennis days".
            (next == "day" || next == "days" || next == "night" || next == "nights") && chunks.getOrNull(i + 1)?.unit?.ofDays == true && chunk.named != null -> {
                chunk.means(Sense.Days(chunk.named!!))
                chunks[i + 1].means(Sense.Filler())
            }
            // "My sleep each night" last week is one of each, "do I sleep each night" what is usual.
            chunk.senses.count { it is Sense.Per } > 1 -> chunk.means(Sense.Per(Grain.DAY, each = !present))
            // "Asleep by 11".
            said == "by" -> chunk.means(if (chunks.getOrNull(i + 1)?.the<Sense.Clock>() != null) Sense.Side(false) else Sense.Filler())
            // "How many floors did I climb", "did my weight climb".
            Cue.UP in chunk && chunk.the<Sense.Act>()?.verb == Verb.CLIMB -> chunk.means(if (last in DOERS || chunks.any { it.the<Sense.Thing>()?.key in setOf("floors", "climb") }) Sense.Act(Verb.CLIMB, chunk.the<Sense.Act>()!!.tense) else Cue.UP)
            // Nobody but one who tells a time means going to bed: "how long was I in bed".
            said == "in bed" && Verb.GO_TO_BED == chunk.the<Sense.Act>()?.verb && !clock -> chunk.means()
            // "Are my runs getting longer".
            workouts && (said.endsWith("longer") || said.endsWith("further") || said.endsWith("farther")) && Cue.MORE in chunk && chunk.the<Sense.Compare>() == null -> chunk.means(Cue.MORE, Sense.Fig(Figure.LENGTH))
            workouts && said.endsWith("shorter") && Cue.LESS in chunk && chunk.the<Sense.Compare>() == null -> chunk.means(Cue.LESS, Sense.Fig(Figure.LENGTH))
            // "Did I sleep in the evening" says what was, "my run" and "the drink" name something.
            chunk.the<Sense.Act>() != null && (chunk.the<Sense.Sport>() ?: chunk.the<Sense.Thing>() ?: chunk.the<Sense.Tag>()) != null -> {
                val does = last in DOERS && last != null
                chunk.means(*chunk.senses.filter { if (does) it !is Sense.Sport && it !is Sense.Thing && it !is Sense.Tag else it !is Sense.Act }.toTypedArray())
            }
        }
    }
}
