package app.openfriday.health.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Volume
import app.openfriday.core.db.HealthDailyEntity
import app.openfriday.core.db.WorkoutEntity
import app.openfriday.health.SleepNight
import app.openfriday.health.SleepScore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass

/** Reads daily summaries and workouts from Health Connect, and writes water and weight back to it. */
@Singleton
class HealthConnectSource @Inject constructor(@ApplicationContext private val context: Context) {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    enum class Availability { AVAILABLE, NEEDS_UPDATE, UNAVAILABLE }

    fun availability(): Availability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Availability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Availability.NEEDS_UPDATE
        else -> Availability.UNAVAILABLE
    }

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    private val readTypes: List<KClass<out Record>> = listOf(
        StepsRecord::class, DistanceRecord::class, FloorsClimbedRecord::class, ActiveCaloriesBurnedRecord::class,
        ExerciseSessionRecord::class, SleepSessionRecord::class, HeartRateRecord::class, RestingHeartRateRecord::class,
        HeartRateVariabilityRmssdRecord::class, WeightRecord::class, BodyFatRecord::class, OxygenSaturationRecord::class,
        BloodPressureRecord::class, BloodGlucoseRecord::class, HydrationRecord::class,
    )

    /** Everything Openfriday asks for. Background and history are extra permissions the user can grant too. */
    val permissions: Set<String> = buildSet {
        readTypes.forEach { add(HealthPermission.getReadPermission(it)) }
        add(HealthPermission.getWritePermission(HydrationRecord::class))
        add(HealthPermission.getWritePermission(WeightRecord::class))
        add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
        add(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
    }

    suspend fun granted(): Set<String> =
        if (availability() == Availability.AVAILABLE) client.permissionController.getGrantedPermissions() else emptySet()

    suspend fun hasAnyRead(): Boolean = granted().any { it.startsWith("android.permission.health.READ_") && it != HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND }

    suspend fun canReadInBackground(): Boolean =
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE &&
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted()

    suspend fun canReadHistory(): Boolean = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in granted()

    /** Daily summaries for [from]..[to], one entity per day that has any data. */
    suspend fun dailies(from: LocalDate, to: LocalDate): List<HealthDailyEntity> {
        val g = granted()
        fun has(c: KClass<out Record>) = HealthPermission.getReadPermission(c) in g
        val start = from.atStartOfDay()
        val end = to.plusDays(1).atStartOfDay()
        val out = mutableMapOf<LocalDate, HealthDailyEntity>()
        fun day(d: LocalDate) = out.getOrPut(d) { HealthDailyEntity(date = d.toString()) }

        val metrics = buildSet {
            if (has(StepsRecord::class)) add(StepsRecord.COUNT_TOTAL)
            if (has(DistanceRecord::class)) add(DistanceRecord.DISTANCE_TOTAL)
            if (has(FloorsClimbedRecord::class)) add(FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL)
            if (has(ActiveCaloriesBurnedRecord::class)) add(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)
            if (has(ExerciseSessionRecord::class)) add(ExerciseSessionRecord.EXERCISE_DURATION_TOTAL)
            if (has(HeartRateRecord::class)) { add(HeartRateRecord.BPM_AVG); add(HeartRateRecord.BPM_MIN); add(HeartRateRecord.BPM_MAX) }
            if (has(RestingHeartRateRecord::class)) add(RestingHeartRateRecord.BPM_AVG)
            if (has(HydrationRecord::class)) add(HydrationRecord.VOLUME_TOTAL)
            if (has(WeightRecord::class)) add(WeightRecord.WEIGHT_AVG)
        }
        if (metrics.isNotEmpty()) {
            val groups = client.aggregateGroupByPeriod(
                AggregateGroupByPeriodRequest(metrics, TimeRangeFilter.between(start, end), Period.ofDays(1)),
            )
            for (grp in groups) {
                val r = grp.result
                val d = grp.startTime.toLocalDate()
                if (r.dataOrigins.isEmpty()) continue
                out[d] = day(d).copy(
                    steps = r[StepsRecord.COUNT_TOTAL],
                    distanceM = r[DistanceRecord.DISTANCE_TOTAL]?.inMeters,
                    floors = r[FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL],
                    activeKcal = r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories,
                    exerciseMin = r[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.toMinutes()?.toInt(),
                    avgHr = r[HeartRateRecord.BPM_AVG]?.toInt(),
                    minHr = r[HeartRateRecord.BPM_MIN]?.toInt(),
                    maxHr = r[HeartRateRecord.BPM_MAX]?.toInt(),
                    restingHr = r[RestingHeartRateRecord.BPM_AVG]?.toInt(),
                    hydrationMl = r[HydrationRecord.VOLUME_TOTAL]?.inMilliliters,
                    weightG = r[WeightRecord.WEIGHT_AVG]?.inGrams?.toLong(),
                )
            }
        }

        val range = TimeRangeFilter.between(start.atZone(zone).toInstant(), end.atZone(zone).toInstant())
        if (has(SleepSessionRecord::class)) {
            // Sleep that ends on a day counts for that day; read from the evening before.
            val sleepRange = TimeRangeFilter.between(start.minusHours(12).atZone(zone).toInstant(), end.atZone(zone).toInstant())
            val nights = readAll(SleepSessionRecord::class, sleepRange).groupBy { SleepScore.nightOf(it.endTime.atZone(zone).toLocalDateTime()) }
            for ((d, sessions) in nights) {
                if (d < from || d > to) continue
                var deep = 0L; var rem = 0L; var light = 0L; var awake = 0L; var total = 0L
                for (s in sessions) {
                    val mins = java.time.Duration.between(s.startTime, s.endTime).toMinutes()
                    var stagedAwake = 0L
                    for (st in s.stages) {
                        val m = java.time.Duration.between(st.startTime, st.endTime).toMinutes()
                        when (st.stage) {
                            SleepSessionRecord.STAGE_TYPE_DEEP -> deep += m
                            SleepSessionRecord.STAGE_TYPE_REM -> rem += m
                            SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING -> light += m
                            SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> { awake += m; stagedAwake += m }
                        }
                    }
                    total += mins - stagedAwake
                }
                val main = sessions.maxBy { java.time.Duration.between(it.startTime, it.endTime) }
                val night = SleepNight(total.toInt(), deep.toInt(), rem.toInt(), light.toInt(), awake.toInt())
                out[d] = day(d).copy(
                    sleepMin = night.totalMin, deepMin = night.deepMin, remMin = night.remMin, lightMin = night.lightMin, awakeMin = night.awakeMin,
                    sleepStart = main.startTime.toEpochMilli(), sleepEnd = main.endTime.toEpochMilli(),
                    sleepScore = SleepScore.score(night),
                )
            }
        }
        // Some watches never write a resting heart rate record. Then use the average while asleep, which is close to it.
        if (has(HeartRateRecord::class)) {
            for ((d, e) in out.entries.toList()) {
                if (e.restingHr != null || e.sleepStart == null || e.sleepEnd == null) continue
                val sleepHr = runCatching {
                    client.aggregate(androidx.health.connect.client.request.AggregateRequest(setOf(HeartRateRecord.BPM_AVG),
                        TimeRangeFilter.between(Instant.ofEpochMilli(e.sleepStart), Instant.ofEpochMilli(e.sleepEnd))))[HeartRateRecord.BPM_AVG]
                }.getOrNull()
                if (sleepHr != null) out[d] = e.copy(restingHr = sleepHr.toInt())
            }
        }
        if (has(HeartRateVariabilityRmssdRecord::class)) {
            readAll(HeartRateVariabilityRmssdRecord::class, range).groupBy { it.time.atZone(zone).toLocalDate() }
                .forEach { (d, l) -> out[d] = day(d).copy(hrvMs = l.map { it.heartRateVariabilityMillis }.average()) }
        }
        if (has(OxygenSaturationRecord::class)) {
            readAll(OxygenSaturationRecord::class, range).groupBy { it.time.atZone(zone).toLocalDate() }
                .forEach { (d, l) -> out[d] = day(d).copy(spo2Avg = l.map { it.percentage.value }.average()) }
        }
        if (has(BodyFatRecord::class)) {
            readAll(BodyFatRecord::class, range).groupBy { it.time.atZone(zone).toLocalDate() }
                .forEach { (d, l) -> out[d] = day(d).copy(bodyFatPct = l.maxBy { it.time }.percentage.value) }
        }
        if (has(BloodPressureRecord::class)) {
            readAll(BloodPressureRecord::class, range).groupBy { it.time.atZone(zone).toLocalDate() }
                .forEach { (d, l) -> val last = l.maxBy { it.time }; out[d] = day(d).copy(systolic = last.systolic.inMillimetersOfMercury, diastolic = last.diastolic.inMillimetersOfMercury) }
        }
        if (has(BloodGlucoseRecord::class)) {
            readAll(BloodGlucoseRecord::class, range).groupBy { it.time.atZone(zone).toLocalDate() }
                .forEach { (d, l) -> out[d] = day(d).copy(glucoseMmol = l.maxBy { it.time }.level.inMillimolesPerLiter) }
        }
        return out.values.sortedBy { it.date }
    }

    /** One day in detail, read live and never stored: steps by hour, heart rate through the day, sleep stages, water entries. */
    data class Intraday(
        val hourlySteps: List<Long>,
        /** Epoch millis to bpm, averaged over 10 minutes. */
        val heart: List<Pair<Long, Int>>,
        /** Start, end (epoch millis) and Health Connect stage type of the main sleep. */
        val stages: List<Triple<Long, Long, Int>>,
        val water: List<Pair<Long, Double>>,
        val heartSources: Set<String>,
        val hasRestingRecord: Boolean,
    )

    suspend fun intraday(date: LocalDate): Intraday {
        val g = granted()
        fun has(c: KClass<out Record>) = HealthPermission.getReadPermission(c) in g
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val range = TimeRangeFilter.between(start, end)
        val hourly = MutableList(24) { 0L }
        if (has(StepsRecord::class)) runCatching {
            client.aggregateGroupByDuration(
                androidx.health.connect.client.request.AggregateGroupByDurationRequest(setOf(StepsRecord.COUNT_TOTAL), range, java.time.Duration.ofHours(1)),
            ).forEach { b ->
                val h = b.startTime.atZone(zone).hour
                hourly[h] = hourly[h] + (b.result[StepsRecord.COUNT_TOTAL] ?: 0L)
            }
        }
        var heart = emptyList<Pair<Long, Int>>()
        var sources = emptySet<String>()
        if (has(HeartRateRecord::class)) runCatching {
            val recs = readAll(HeartRateRecord::class, range)
            sources = recs.map { it.metadata.dataOrigin.packageName }.toSet()
            heart = recs.flatMap { r -> r.samples.map { it.time.toEpochMilli() to it.beatsPerMinute } }
                .groupBy { it.first / 600_000L }.toSortedMap()
                .map { (slot, l) -> slot * 600_000L + 300_000L to l.map { it.second }.average().toInt() }
        }
        val resting = has(RestingHeartRateRecord::class) && runCatching { readAll(RestingHeartRateRecord::class, range).isNotEmpty() }.getOrDefault(false)
        var stages = emptyList<Triple<Long, Long, Int>>()
        if (has(SleepSessionRecord::class)) runCatching {
            val sleepRange = TimeRangeFilter.between(start.minusSeconds(12 * 3600), end)
            readAll(SleepSessionRecord::class, sleepRange)
                .filter { SleepScore.nightOf(it.endTime.atZone(zone).toLocalDateTime()) == date }
                .maxByOrNull { java.time.Duration.between(it.startTime, it.endTime) }
                ?.let { s ->
                    stages = if (s.stages.isNotEmpty()) s.stages.map { Triple(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.stage) }
                    else listOf(Triple(s.startTime.toEpochMilli(), s.endTime.toEpochMilli(), SleepSessionRecord.STAGE_TYPE_SLEEPING))
                }
        }
        val water = if (has(HydrationRecord::class)) runCatching {
            readAll(HydrationRecord::class, range).map { it.endTime.toEpochMilli() to it.volume.inMilliliters }.sortedBy { it.first }
        }.getOrDefault(emptyList()) else emptyList()
        return Intraday(hourly, heart, stages, water, sources, resting)
    }

    suspend fun workouts(from: LocalDate, to: LocalDate): List<WorkoutEntity> {
        if (HealthPermission.getReadPermission(ExerciseSessionRecord::class) !in granted()) return emptyList()
        val range = TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant())
        val g = granted()
        return readAll(ExerciseSessionRecord::class, range).map { s ->
            val r = TimeRangeFilter.between(s.startTime, s.endTime)
            val agg = runCatching {
                client.aggregate(
                    androidx.health.connect.client.request.AggregateRequest(
                        buildSet {
                            if (HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class) in g) add(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)
                            if (HealthPermission.getReadPermission(DistanceRecord::class) in g) add(DistanceRecord.DISTANCE_TOTAL)
                            if (HealthPermission.getReadPermission(HeartRateRecord::class) in g) add(HeartRateRecord.BPM_AVG)
                        },
                        r,
                    ),
                )
            }.getOrNull()
            WorkoutEntity(
                id = s.metadata.id, type = s.exerciseType, title = s.title,
                start = s.startTime.toEpochMilli(), end = s.endTime.toEpochMilli(),
                kcal = agg?.get(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)?.inKilocalories,
                distanceM = agg?.get(DistanceRecord.DISTANCE_TOTAL)?.inMeters,
                avgHr = agg?.get(HeartRateRecord.BPM_AVG)?.toInt(),
                source = s.metadata.dataOrigin.packageName,
            )
        }
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, range: TimeRangeFilter): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val resp = client.readRecords(ReadRecordsRequest(type, range, pageToken = token))
            out += resp.records
            token = resp.pageToken
        } while (token != null)
        return out
    }

    suspend fun writeWater(ml: Double, at: Instant = Instant.now()): Boolean = write {
        val offset = ZonedDateTime.ofInstant(at, zone).offset
        HydrationRecord(
            startTime = at.minusSeconds(60), startZoneOffset = offset, endTime = at, endZoneOffset = offset,
            volume = Volume.milliliters(ml), metadata = Metadata.manualEntry(),
        )
    }

    suspend fun writeWeight(kg: Double, at: Instant = Instant.now()): Boolean = write {
        WeightRecord(time = at, zoneOffset = ZonedDateTime.ofInstant(at, zone).offset, weight = Mass.kilograms(kg), metadata = Metadata.manualEntry())
    }

    private suspend fun write(record: () -> Record): Boolean = runCatching {
        client.insertRecords(listOf(record()))
        true
    }.getOrDefault(false)
}

/** Names for the common exercise types; Health Connect only gives a number. */
fun exerciseName(type: Int, title: String?): String = title?.takeIf { it.isNotBlank() } ?: when (type) {
    ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walk"
    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "Run"
    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Treadmill run"
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "Cycling"
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Indoor cycling"
    ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "Pool swim"
    ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Open water swim"
    ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "Hike"
    ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "Yoga"
    ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Strength training"
    ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
    ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "Elliptical"
    ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "Badminton"
    ExerciseSessionRecord.EXERCISE_TYPE_CRICKET -> "Cricket"
    ExerciseSessionRecord.EXERCISE_TYPE_FOOTBALL_AMERICAN, ExerciseSessionRecord.EXERCISE_TYPE_SOCCER -> "Football"
    ExerciseSessionRecord.EXERCISE_TYPE_TENNIS -> "Tennis"
    ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS -> "Table tennis"
    ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING -> "Stairs"
    ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "Pilates"
    ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> "Dance"
    else -> "Workout"
}
