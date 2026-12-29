package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import java.time.DayOfWeek
import java.time.LocalDate

internal val ENGLISH_NUMBERS = NumberWords(
    small = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    ).mapIndexed { value, name -> name to value }.toMap(),
    tens = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90),
    hundred = setOf("hundred"),
    thousand = setOf("thousand", "k"),
    one = setOf("a", "an"),
    and = setOf("and"),
    half = listOf(listOf("and", "a", "half")),
    halfOf = listOf(listOf("half", "an"), listOf("half", "a"), listOf("half")),
    units = units(
        Measure.HOURS to "hour hours h hr hrs", Measure.MINUTES to "minute minutes min mins", Measure.SECONDS to "second seconds sec secs", Measure.STEPS to "step steps",
        Measure.KM to "km kms kilometer kilometers kilometre kilometres", Measure.METERS to "meter meters metre metres m", Measure.MILES to "mile miles mi", Measure.KCAL to "calorie calories kcal cal cals kcals",
        Measure.KG to "kg kgs kilo kilos kilogram kilograms", Measure.POUNDS to "pound pounds lb lbs", Measure.GRAMS to "gram grams g", Measure.LITERS to "liter liters litre litres l",
        Measure.MILLILITERS to "ml mls milliliters millilitres", Measure.GLASSES to "glass glasses cup cups", Measure.OUNCES to "oz ounce ounces", Measure.BPM to "bpm beats", Measure.PERCENT to "% percent",
        Measure.POINTS to "point points", Measure.DEGREES to "degree degrees", Measure.FLOORS to "floor floors flight flights", Measure.TIMES to "times x", Measure.DAYS to "day days",
        Measure.NIGHTS to "night nights", Measure.WEEKS to "week weeks", Measure.MONTHS to "month months", Measure.YEARS to "year years",
        Measure.KMH to "kmh kph", Measure.MPH to "mph",
    ),
    rows = rows(
        Measure.KMH to "km h; km per hour; km an hour; kms per hour; kilometers per hour; kilometers an hour; kilometres per hour; kilometres an hour", Measure.MPH to "miles per hour; miles an hour; mi h",
        Measure.PACE to "min km; min per km; minutes per km; minutes a km; min per kilometer; minutes per kilometer; minutes a kilometer; min per kilometre; minutes per kilometre; minutes a kilometre",
        Measure.MILE_PACE to "min mile; min mi; min per mile; minutes per mile; minutes a mile; minute mile; minute miles",
        Measure.BPM to "beats per minute; beats a minute; times per minute; times a minute",
    ),
    paces = rows(
        Measure.PACE to "km; per km; a km; min km; min per km; minutes per km; per kilometer; a kilometer; per kilometre; a kilometre; minutes per kilometer; minutes per kilometre",
        Measure.MILE_PACE to "mile; mi; per mile; a mile; min mile; min mi; min per mile; minutes per mile; per mi",
    ),
    over = setOf("over"),
    percent = listOf(listOf("%"), listOf("percent"), listOf("per", "cent")),
    midnight = listOf(listOf("midnight")),
    noon = listOf(listOf("noon"), listOf("midday")),
    morning = listOf(listOf("am"), listOf("a", "m"), listOf("in", "the", "morning")),
    afternoon = listOf(listOf("pm"), listOf("p", "m"), listOf("in", "the", "afternoon")),
    evening = listOf(listOf("in", "the", "evening"), listOf("at", "night")),
    oClock = listOf(listOf("o", "clock"), listOf("oclock")),
)

/** The words people use in English for their own health, and how they use them. */
internal fun english(): Language = Language("en", Lexicon().apply {
    common(Numbers(ENGLISH_NUMBERS))
    verbs()
    times()
    englishWords()
}, ENGLISH_REAL, ::settleEnglish)

/** Found by trying the repair of [Typos] on the most used words: these are the ones that it would have taken for something else. */
private val ENGLISH_REAL = (
    "accent advise alight assent associate associates baring barley batter beast bellow berating beta betas bets bikers bitter bloods booster booted booth boots bottle bottled braking broker " +
        "brunt bugger burner caches caching caller cashed casing catchy changers chanted chanting checker chicks classed clicked coffers comers compete competed competing completion composting computed " +
        "computer consul consumers contract contras contrition controller county coupled couples coveted crab crabs crashes crusher crushers currant curved curves cushing cusp dairy deceased deprecation " +
        "depresses deprive derivation derive derived descent dipper disruption divest diving doping dosing doubled drifter driver drivers droop droves drunks earner east entrees expanded extras faction " +
        "failures fasted father fats felling fester fights filing fitted floods footballer form futures gainer gamers givers grader grades grande grands grater groped grounds header hearing hearty " +
        "heeded helper herder highlight hikers hither hurst infested infraction interferon jogger jumper keeling lacing leaver leavers lengthy lest lifers lifters lighted linger litter " +
        "litters logger looker loomed looming loose looses losses lovers lugging makers managers marches masking massed masses massing matched matted medals meddle mediate mediated mighty moons " +
        "movers mowing muddle neatly nursed nurses oppose oust outsider parson passer passers pats patter paused paying peeked peoples periods persona pictures pimping pitting placed placer " +
        "places plated plating player pleaser plying pointy polo potion precious presenting preset prevention profession qualify quartet quiet racking rafting raging raided raiding raisin raking ranger " +
        "rangers raring raving rearing recorder refresher regards relate relatives relayed resets respondent retard retracting reviews ridding riders risers risking sanding sawing saying scaled scales scorer " +
        "scorers seeping sending sewing shaped shaper shapes shared shifter shifty shirts shorty shouting shredding shreds shrink sifted sifting sing singles sings sinning sipped sipping skimming " +
        "skipper slimmer slipped slipping smarty solids spewed spices spilt spirit spokes spooner sporty spreads spurts stables staging standards stared staring starred starring starter starts staves " +
        "steaks steep stooped stoops stopper strand stranding stranger strayed strays stream streams strike stringer strokes summer supper supporters suppose surfer tables tacking takers talking tanker " +
        "tasking tending tensed tenses theses thingy thirds thongs tide tiered timers tipped tipping topper toppled traced tracer tracing trainer trial trials tried tuning turing turner variable walker walled " +
        "walling waning warmed warming warp watcher watchers weakly wether winder worker worthy writs"
).split(' ').toSet()

/** What one does goes by the same word as what one is used to doing, so the plain form tells neither: "did I sleep", "do I sleep". */
private fun Lexicon.verbs() {
    fun verb(plain: String, past: String, more: String = "", present: String = "") = forms(plain, present, past, "$plain $more")

    /** Those that only add their endings: "log, logs, logged, logging". */
    fun plain(verbs: String) = verbs.split(' ').forEach { word ->
        val stem = if (word.endsWith("e")) word.dropLast(1) else word
        verb(word, "${stem}ed", "${stem}ing", word + if (word.endsWith("ss") || word.endsWith("sh") || word.endsWith("ch")) "es" else "s")
    }

    /** Those that also double their last letter. */
    fun doubled(verbs: String) = verbs.split(' ').forEach { word -> (word + word.last()).let { verb(word, "${it}ed", "${it}ing", "${word}s") } }

    verb("sleep", "slept", "sleeping", "sleeps")
    verb("spend", "spent", "spending", "spends")
    verb("wake", "woke woken waked", "waking", "wakes")
    verb("rise", "rose risen", "rising", "rises")
    verb("go", "went gone", "going", "goes")
    verb("get", "got gotten", "getting", "gets")
    verb("fall", "fell fallen", "falling", "falls")
    verb("take", "took taken", "taking", "takes")
    verb("stay", "stayed", "staying", "stays")
    verb("lie", "lay lain", "lying", "lies")
    verb("run", "ran", "running", "runs")
    verb("ride", "rode ridden", "riding", "rides")
    verb("swim", "swam swum", "swimming", "swims")
    verb("play", "played", "playing", "plays")
    verb("lose", "lost", "losing", "loses")
    verb("drink", "drank drunk", "drinking", "drinks")
    verb("eat", "ate eaten", "eating", "eats")
    verb("have", "had", "having", "has")
    verb("burn", "burned burnt", "burning", "burns")
    verb("stand", "stood", "standing", "stands")
    verb("wear", "wore worn", "wearing", "wears")
    verb("travel", "traveled travelled", "traveling travelling", "travels")
    verb("hit", "", "hitting", "hits")
    verb("meet", "met", "meeting", "meets")
    verb("beat", "beaten", "beating", "beats")
    verb("break", "broke broken", "breaking", "breaks")
    verb("do", "did done", "doing", "does")
    verb("make", "made", "making", "makes")
    verb("feel", "felt", "feeling", "feels")
    verb("be", "was were", "be been being am is are")
    verb("become", "became", "becoming", "becomes")
    verb("come", "came", "coming", "comes")
    verb("grow", "grew grown", "growing", "grows")
    verb("put", "", "putting", "puts")
    verb("shed", "", "shedding", "sheds")
    verb("keep", "kept", "keeping", "keeps")
    verb("leave", "left", "leaving", "leaves")
    verb("give", "gave given", "giving", "gives")
    verb("catch", "caught", "catching", "catches")
    verb("fulfil", "fulfilled", "fulfilling", "fulfils")
    plain(
        "doze walk cycle bike hike train work exercise lift weigh gain consume climb breathe move toss use measure check meditate rest recover reach achieve complete exceed pass need turn call pump drift look watch " +
            "miss fail surpass accomplish cross crush close fulfill attain manage cause allow prevent respond react shift scroll jump",
    )
    doubled("nap jog slim nod log skip drop dip stop top step")
}

private val MONTHS = listOf("january jan", "february feb", "march mar", "april apr", "may", "june jun", "july jul", "august aug", "september sep sept", "october oct", "november nov", "december dec")
private val WEEKDAYS = listOf("monday mon", "tuesday tue tues", "wednesday wed", "thursday thu thurs", "friday fri", "saturday sat", "sunday sun")

private fun Lexicon.times() {
    val units = mapOf(Grain.WEEK to Measure.WEEKS, Grain.MONTH to Measure.MONTHS, Grain.YEAR to Measure.YEARS)
    slot("@mon") { MONTHS.forEachIndexed { i, names -> say(i + 1, names.replace(' ', ';')) } }
    // "May" and "march" are other words too, and "mar", "jun" and the like months only within a date.
    slot("@month") { MONTHS.forEachIndexed { i, names -> if (i != 4) say(i + 1, names.substringBefore(' ')) } }
    slot("@day") { WEEKDAYS.forEachIndexed { i, names -> say(DayOfWeek.of(i + 1), names.replace(' ', ';')) } }
    slot("@days") { WEEKDAYS.forEachIndexed { i, names -> say(DayOfWeek.of(i + 1), names.split(' ').joinToString(";") { "${it}s" }) } }
    slot("@unit") {
        say(Grain.WEEK, "week")
        say(Grain.MONTH, "month")
        say(Grain.YEAR, "year")
    }
    slot("@units") {
        say(Grain.DAY, "day; days; night; nights")
        say(Grain.WEEK, "week; weeks")
        say(Grain.MONTH, "month; months")
        say(Grain.YEAR, "year; years")
    }
    slot("@many") {
        say(Grain.DAY, "days; nights")
        say(Grain.WEEK, "weeks")
        say(Grain.MONTH, "months")
        say(Grain.YEAR, "years")
    }
    slot("@nth") { say("@n (st|nd|rd|th); @n") { at(0) }; ORDINALS.forEachIndexed { i, name -> say(i + 1, name) } }
    // The year a month or a date is of.
    slot("@of") {
        say("(of|in) @year; @year") { at(0) }
        say("(of|in) last year; last year") { now.today.year - 1 }
        say("(of|in) this year; this year") { now.today.year }
    }
    slot("@holiday") {
        say(BrazilHoliday.CHRISTMAS, "christmas [day]; xmas [day]")
        say(BrazilHoliday.CHRISTMAS_EVE, "(christmas|xmas) eve")
        say(BrazilHoliday.NEW_YEARS_EVE, "new (years|year) eve; nye")
        say(BrazilHoliday.NEW_YEAR, "new (years|year) [day]")
        say(BrazilHoliday.GOOD_FRIDAY, "good friday")
    }
    slot("@date") {
        say("@written") { at<LocalDate>(0) }
        say("[the] @nth [of] @mon [@of]") { calendar.date(at(0), at(1), values.getOrNull(2) as Int?) }
        say("@mon [the] @nth [@of]") { calendar.date(at(1), at(0), values.getOrNull(2) as Int?) }
        say("the @n (st|nd|rd|th)") { calendar.date(at(0)) }
        say("the @n (st|nd|rd|th) of last month") { calendar.one(Grain.MONTH, 1).first?.let { first -> at<Int>(0).takeIf { it <= first.lengthOfMonth() }?.let(first::withDayOfMonth) } }
        say("@holiday [@of]") { calendar.holiday(at(0), values.getOrNull(1) as Int?) }
    }

    fun one(patterns: String, make: Found.() -> Period?) = say(patterns) { make()?.let(Sense::Time) }

    one("today; [for|from] today; so far today; today so far") { calendar.day(now.today, near = true) }
    one("yesterday; [for|from] yesterday; the previous day") { calendar.day(now.today.minusDays(1), near = true) }
    one("[the] day before yesterday") { calendar.day(now.today.minusDays(2), near = true) }
    one("last night; [for|from] last night; [this|the] past night; tonight; overnight last night; yesterday night; the night of yesterday") { calendar.night(now.today) }
    for (part in HomePressure.Part.entries) part.name.lowercase().let { word ->
        say("[earlier] this $word") { listOf(Sense.Time(calendar.day(now.today, near = true)!!), Cue.BY_DAY, Sense.At(part)) }
        say("yesterday $word") { listOf(Sense.Time(calendar.day(now.today.minusDays(1), near = true)!!), Cue.BY_DAY, Sense.At(part)) }
    }
    say("last night sleep") { listOf(Sense.Thing("sleep"), Sense.Time(calendar.night(now.today)!!)) }
    one("[my] latest night") { calendar.night(now.today, lastOne = true) }
    one("[the] night before last; [the] previous night; two nights ago; 2 nights ago; the other night") { calendar.night(now.today.minusDays(1)) }
    say("[the] night before") { listOfNotNull(calendar.night(now.today.minusDays(1))?.let(Sense::Time), Cue.THE_ONE_BEFORE) }
    one("[on] @day night; the night of @day; [on] last @day night") { calendar.night(calendar.weekday(at(0)).plusDays(1)) }
    one("[on] the night of [the] @date; [on] @date night; [on] the night of [the] @date to [the] @date") { calendar.night(at<LocalDate>(0).plusDays(1)) }

    say("[the] day before") { listOfNotNull(calendar.day(now.today.minusDays(2))?.let(Sense::Time), Cue.THE_ONE_BEFORE) }

    one("[(on|for|at|around|during)] @date") { calendar.day(at(0)) }
    one("over @holiday [@of]") { calendar.holiday(at(0), values.getOrNull(1) as Int?)?.let { calendar.day(it) } }
    one("@n @units (ago|back); @n @units earlier") { calendar.ago(at(0), at(1)) }
    one("a couple (of|) (days|nights) ago") { calendar.ago(2, Grain.DAY) }
    one("a couple (of|) @units ago") { calendar.ago(2, at(0)) }
    say("in (a|one) [single] @unit") { listOfNotNull(Sense.Of(units.getValue(at(0))), calendar.last(1, at(0))?.let(Sense::Within)) }
    say("(in|within|during|over) @n @units") { if (at<Int>(0) == 1) null else calendar.last(at(0), at(1))?.let(Sense::Within) }

    one("[(in|for|during|of|from|over)] [(this|the current|my)] (this|current) @unit [so far]; so far this @unit; [(in|for|during)] my @unit") { calendar.one(at(0)) }
    one("[the] week of [the] @date") { calendar.start(Grain.WEEK, at(0)).let { calendar.span(it, it.plusDays(6), Grain.WEEK) } }
    one("[(in|for|during|of|from|over)] last @unit") { calendar.one(at(0), 1) }
    say("[(in|for|during|of|from|over)] [the] (previous|prior) @unit; [the] @unit before") { listOf(Sense.Time(calendar.one(at(0), 1)), Cue.THE_ONE_BEFORE) }
    one("[(in|for|during|of|from)] [the] @unit before last") { calendar.one(at(0), 2) }
    say("[(in|for|during|at|to|over)] [the] same (period|time|days|week|day|date|dates|point) [(of|in)] last @unit") { Sense.SameTime(at(0)) }
    say(Sense.SameTime(Grain.YEAR, whole = true), "[(in|for|during|to)] [the] same month [(of|in)] last year")
    one("[(in|for|during|of|from|over)] the (last|past) @unit; [(in|for|during|of|from|over)] past @unit; [(in|for|during|of|from|over)] the last one @unit") { calendar.last(1, at(0)) }
    one("[(in|for|during|of|from|over|across)] [(the|my|these)] (last|past|previous|recent) @n @units; [(in|for|during|of|from|over)] [the] @n (last|past|previous) @many; [(for|over)] these @n @units") { calendar.last(at(0), at(1)) }
    // "On how many days of the last 30".
    say("days (of|in|out of) the last @n") { calendar.last(at(0), Grain.DAY)?.let { listOf(Sense.Of(Measure.DAYS, many = true), Sense.Time(it)) } }
    say("nights (of|in|out of) the last @n") { calendar.last(at(0), Grain.DAY)?.let { listOf(Sense.Of(Measure.NIGHTS, many = true), Sense.Time(it)) } }
    one("[(in|for|during|of|from|over)] [the] (last|past) couple [of] @units") { calendar.last(2, at(0)) }
    for ((words, count, grain) in listOf(Triple("days|nights", 7, Grain.DAY), Triple("weeks", 4, Grain.WEEK), Triple("months", 3, Grain.MONTH), Triple("years", 3, Grain.YEAR))) {
        one("[(in|for|during|of|from|over)] [(the|these)] (last|past|recent) [few] ($words)") { calendar.last(count, grain) }
    }
    one("[(in|for|during|of|from|over)] [(the|this)] (last|past) quarter") { calendar.last(3, Grain.MONTH) }
    one("[(in|for|during|of)] (this|the current) quarter") { calendar.part(3, (now.today.monthValue - 1) / 3 + 1, now.today.year) }
    ORDINALS.take(4).forEachIndexed { i, name ->
        one("[(in|for|during|of)] [the] $name quarter [@of]; q${i + 1} [@of]") { calendar.part(3, i + 1, values.getOrNull(0) as Int?) }
        if (i < 2) one("[(in|for|during|of)] [the] $name half (of the year|@of)") { calendar.part(6, i + 1, values.getOrNull(0) as Int?) }
    }
    one("[(in|at|from)] [the] (beginning|start) of [the] (year|this year); early this year") { calendar.part(3, 1) }
    one("[(in|at)] [the] (beginning|start) of last year; early last year") { calendar.part(3, 1, now.today.year - 1) }
    one("[(in|at)] [the] end of [the] (year|this year); late this year") { calendar.part(3, 4) }
    one("[(in|at)] [the] end of last year; late last year") { calendar.part(3, 4, now.today.year - 1) }
    one("[(in|at)] [the] (beginning|start) of (the|this) month; early this month") { calendar.one(Grain.MONTH).first?.let { calendar.span(it, it.plusDays(9)) } }
    one("[(in|at)] [the] end of last month; late last month") { calendar.one(Grain.MONTH).first?.let { calendar.span(it.minusDays(10), it.minusDays(1)) } }
    one("[(in|at)] (early|[the] beginning of|[the] start of) @month [@of]") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.let { calendar.span(it, it.plusDays(9)) } }
    one("[(in|at)] (late|[the] end of) @month [@of]") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.plusMonths(1)?.let { calendar.span(it.minusDays(10), it.minusDays(1)) } }
    one("[(in|for|during|over)] [the] first (half|two weeks) of @month [@of]") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.let { calendar.span(it, it.plusDays(14)) } }
    one("[(in|for|during|over)] [the] second half of @month [@of]") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.let { calendar.span(it.plusDays(15), it.plusMonths(1).minusDays(1)) } }

    one("[(in|for|during|of|from|over|all|the month of|in the month of)] @month [@of]; (in|for|during|of|from|over) @mon [@of]; @mon @of") { calendar.month(at(0), values.getOrNull(1) as Int?) }
    one("[(in|for|during|of|from)] last @month") { calendar.month(at(0))?.let { month -> if (month.first?.month == now.today.month) calendar.month(at(0), now.today.year - 1) else month } }
    one("[(in|for|during|of|from|the year|in the year)] @year") { calendar.year(at(0)) }
    one("(since|starting|from|beginning) [the] @date [(on|onwards|until now|to now|to today|until today|through today)]") { calendar.since(at(0)) }
    one("since [(early|the start of|the beginning of)] @mon [@of]; from @mon [@of] (on|onwards|until now|to now|to today|until today|through today)") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.let(calendar::since) }
    one("since @year; from @year (on|onwards|until now|to now|to today)") { calendar.since(LocalDate.of(at(0), 1, 1)) }
    one("since [last] @day; from @day (to|until) (today|now)") { calendar.since(calendar.weekday(at(0))) }
    one("since last @unit") { calendar.one(at(0), 1).first?.let(calendar::since) }
    one("since [the] (start|beginning) of (the|this) @unit; @unit to date; (ytd)") { calendar.one(values.getOrNull(0) as Grain? ?: Grain.YEAR).first?.let(calendar::since) }
    one("since yesterday") { calendar.since(now.today.minusDays(1)) }
    one("(from|between) [the] @date (to|through|until|till|and) [the] @date; @date (to|through|until) @date") { between(calendar.day(at(0)), calendar.day(at(1))) }
    one("(from|between) @mon [the] @nth (to|through|until|till|and) [the] @nth; @mon @nth (to|through) @nth") { calendar.date(at(2), at(0))?.let { ending(at(1), it) } }
    one("(from|between) the @nth (to|through|until|till|and) [the] @nth [(of|in) @mon]; (from|between) the @nth (to|through|until|till|and) [the] @nth") { calendar.date(at(1), values.getOrNull(2) as Int?)?.let { ending(at(0), it) } }
    one("(from|between) @mon [@of] (to|through|until|till|and) @mon [@of]") { months(values) }
    one("(from|between) @year (to|through|until|till|and) @year") { between(calendar.year(at(0)), calendar.year(at(1))) }
    one("between last @unit and this @unit; from last @unit to this @unit") { between(calendar.one(at(0), 1), calendar.one(at(1))) }
    one("of all time; all time; in my [whole|entire] life; in [my] history; since (the beginning|the start|i started [using [the|this|my] (band|app|watch|bracelet)]); ever since [i started]; since i got (the|this|my) (band|watch|bracelet); in all my (data|history); in my (data|records|history)") {
        calendar.span(null, now.today)
    }
    one("now; right now; currently; lately; recently; these days; nowadays; at the moment; of late; as of late; at present") { calendar.last(4, Grain.WEEK)?.copy(near = true) }

    // "On the weekend" is every one of them or the last one: the verb tells which.
    fun days(which: Which, patterns: String, last: (Found.() -> Period?)? = null) = say(patterns) { Sense.Days(which, last?.invoke(this)) }
    val weekend = Which.Weekdays(Which.WEEKEND)
    val week = Which.Weekdays(Which.WEEK)
    days(weekend, "[(on|during|over|at)] [the] weekends; [(on|during)] weekend (days|nights); every weekend; [(on|during)] each weekend")
    days(weekend, "[(on|during|over|at)] [the] weekend; this weekend; (over|during|on|at) this weekend") { calendar.weekend() }
    one("[(on|during|over|for)] [the] (last|past) weekend") { calendar.weekend() }
    one("[(on|during|over|for)] [the] weekend before last") { calendar.weekend(1) }
    days(week, "[(on|during)] [the] (weekdays|weekday); [(on|during)] (weeknights|weeknight); [(on|during)] week (days|nights); during the week; midweek; on school nights")
    days(Which.Kind(DayKind.WORK), "[(on|during)] [my] (workdays|workday|working days|work days|working day|work day|days i work|days at work|days that i work|days when i work); when i (work|am working|am at work); at work; on work nights")
    days(Which.Kind(DayKind.OFF), "[(on|during)] [my] (days off|day off|off days|non working days|days i do not work|days without work); when i (am off|do not work|am not working|have the day off)")
    days(Which.Holiday, "[(on|during|over)] [(the|public|bank|national)] (holidays|holiday)")
    say("[on] @days; (on|) (every|each) @day; on any @day; on a @day") { Sense.Days(Which.Weekdays(setOf(at(0)))) }
    say("[(on|for)] @day") { Sense.Days(Which.Weekdays(setOf(at(0))), calendar.day(calendar.weekday(at(0)))) }
    one("[(on|for)] (last|this|this past|this last) @day") { calendar.day(calendar.weekday(at(0))) }
    say("[from] @day (to|through) @day") {
        val (first, last) = at<DayOfWeek>(0) to at<DayOfWeek>(1)
        Sense.Days(Which.Weekdays(generateSequence(first) { if (it == last) null else it + 1 }.toSet()))
    }

    ORDINALS.drop(1).take(5).forEachIndexed { i, name -> say(Sense.Nth(i + 2), "[(the|my)] $name; [(the|my)] ${i + 2} (nd|rd|th)") }
    say(Sense.Nth(2), "[the] runner up")

    say(
        Sense.No(Understood.Why.FUTURE),
        "tomorrow; [the] day after tomorrow; tomorrow night; [(in|for|over|during)] [the] next [@n] @units; [(in|for|over|during)] next [@n] @units; in the future; (will|would|shall) (i|my); (i|it) will; going to (weigh|run|walk|be); predict; forecast",
    )
}

private val ORDINALS = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")

/** From one month to another, each with the year that was said of it, if any was. */
private fun Found.months(values: List<Any>): Period? {
    val said = ArrayList<Pair<Int, Int?>>()
    for (value in values) if (value is Int && value <= 12) said += value to null else if (value is Int) said[said.lastIndex] = said.last().first to value
    val (from, to) = said.first() to said.last()
    val last = calendar.month(to.first, to.second) ?: return null
    val first = calendar.month(from.first, from.second ?: to.second?.let { if (from.first > to.first) it - 1 else it }) ?: return null
    // "Between November and October" are two months where they are compared, and most of a year where they aren't.
    val start = if (first.last > last.last) calendar.month(from.first, (first.first?.year ?: 0) - 1) else first
    return between(start, last)?.copy(ends = first to last)
}
