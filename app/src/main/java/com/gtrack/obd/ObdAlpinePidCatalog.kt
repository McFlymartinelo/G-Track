package com.gtrack.obd

/**
 * Catalogue PID Alpine (mode 22, format Torque / FT86) issu de Configuration_PIDs_Telemetrie.
 * [telemetryQueries] alimente la télémétrie G-Track (avec headers CAN et writers de snapshot).
 */
object ObdAlpinePidCatalog {

    /** Header CAN par défaut (ECU moteur) pour les PID marqués « ALL » et les PID mode 01. */
    const val DEFAULT_HEADER = "7E0"

    data class Definition(
        val name: String,
        val shortName: String,
        val modeAndPid: String,
        val equation: String,
        val units: String,
        val header: String = "ALL"
    )

    /** Liste documentaire complète (tableau constructeur). */
    val allDefinitions: List<Definition> = listOf(
        Definition("Angle Papillon", "A Pap", "221117", "100 * A / 255", "%"),
        Definition("Angle Pédale Accel", "A Ped Accel", "0149", "100 * A / 255", "%"),
        Definition("Angle Volant", "A Vol", "220100", "0.1 * combine(A,B) - 3276.7", "°", "740"),
        Definition("Batterie Courant", "Batt I", "226082", "combine(A,B)", "A", "745"),
        Definition("Batterie SOC", "Batt SOC", "222958", "0.5 * A + 69", "%"),
        Definition("Batterie Tempé", "Batt T", "224039", "A - 40", "°C", "745"),
        Definition("Batterie Tension", "Batt U", "221103", "0.08 * A", "V"),
        Definition("Carburant restant", "Carb rest", "221114", "63 - 0.52 * A", "L"),
        Definition("Charge Moteur", "Ch Mot", "221117", "A / 2.55", "%"),
        Definition("Couple Moteur", "C Mot", "222004", "0.5 * combine(A,B) - 400", "Nm"),
        Definition("Pneu ArD TPMS Low", "P ArD TPMS L", "228030", "A", "-", "745"),
        Definition("Pneu ArD Press", "P ArD P", "228031", "0.0075 * combine(A,B)", "bar", "745"),
        Definition("Pneu ArD Tempé", "P ArD T", "228032", "A - 30", "°C", "745"),
        Definition("Pneu ArG TPMS Low", "P ArG TPMS L", "228023", "A", "-", "745"),
        Definition("Pneu ArG Press", "P ArG P", "228024", "0.0075 * combine(A,B)", "bar", "745"),
        Definition("Pneu ArG Tempé", "P ArG T", "228025", "A - 30", "°C", "745"),
        Definition("Pneu AvD TPMS Low", "P AvD TPMS L", "228016", "A", "-", "745"),
        Definition("Pneu AvD Press", "P AvD P", "228017", "0.0075 * combine(A,B)", "bar", "745"),
        Definition("Pneu AvD Tempé", "P AvD T", "228018", "A - 30", "°C", "745"),
        Definition("Pneu AvG TPMS Low", "P AvG TPMS L", "228009", "A", "-", "745"),
        Definition("Pneu AvG Press", "P AvG P", "228010", "0.0075 * combine(A,B)", "bar", "745"),
        Definition("Pneu AvG Tempé", "P AvG T", "228011", "A - 30", "°C", "745"),
        Definition("Pression Admission", "P Adm", "010B", "10 * MAP", "mbar"),
        Definition("Pression Atmo", "P Atmo", "222009", "combine(A,B) / 51.2", "mbar"),
        Definition("Pression Freins", "P Freins", "22223E", "A", "bar"),
        Definition("Pression Huile Moteur", "P Huil Mot", "221278", "0.005 * combine(A,B)", "bar"),
        Definition("Régime Moteur", "RPM Mot", "221201", "12.5 * combine(A,B)", "RPM"),
        Definition("Rapport Engagé", "Rap BV", "222C04", "A", "-"),
        Definition("Rapport Pré-Engagé", "Rap BV Pré", "222C03", "A", "-"),
        Definition("Tempé Admission", "T Adm", "221106", "A - 50", "°C"),
        Definition("Tempé Cata", "T Cata", "013C", "(combine(A,B))/10 - 40", "°C"),
        Definition("Tempé Exter", "T Ext", "2220DE", "0.1 * combine(A,B) - 400", "°C"),
        Definition("Tempé Gaz Échappement", "T Gaz Ech", "2230B2", "0.02 * combine(A,B)", "°C"),
        Definition("Tempé Huile Carter BV", "T Huile BV", "2220A1", "combine(A,B) / 4", "°C", "7E1"),
        Definition("Tempé Huile Moteur", "T Huile Mot", "22111F", "A - 50", "°C"),
        Definition("Tempé LdR", "T LdR", "221101", "A - 50", "°C"),
        Definition("Vitesse Vh", "Vit Vh", "221102", "2 * A", "km/h")
    )

    private fun ext(
        pid: String,
        modeAndPid: String?,
        header: String?,
        decoder: ObdPidDecoder,
        writer: ObdSnapshotWriter
    ) = ObdPidQuery(
        pidHex = pid,
        field = ObdTelemetryField.EXTENDED,
        modeAndPid = modeAndPid,
        decoder = decoder,
        header = header,
        writer = writer
    )

    /** PIDs interrogés pour le tableau de bord (capteurs principaux + métriques étendues). */
    fun telemetryQueries(): List<ObdPidQuery> = listOf(
        // Capteurs principaux (champs natifs)
        ObdPidQuery("1102", ObdTelemetryField.SPEED, "221102", ObdAlpineDecoders::speedKmh),
        ObdPidQuery("1201", ObdTelemetryField.RPM, "221201", ObdAlpineDecoders::rpm),
        ObdPidQuery("1117", ObdTelemetryField.THROTTLE, "221117", ObdAlpineDecoders::throttlePercent),
        ObdPidQuery("1117", ObdTelemetryField.ENGINE_LOAD, "221117", ObdAlpineDecoders::engineLoadPercent),
        ObdPidQuery("1101", ObdTelemetryField.COOLANT, "221101", ObdAlpineDecoders::coolantC),
        ObdPidQuery("111F", ObdTelemetryField.OIL_TEMP, "22111F", ObdAlpineDecoders::oilTempC),
        ObdPidQuery("2009", ObdTelemetryField.BAROMETRIC, "222009", ObdAlpineDecoders::baroKpa),
        ObdPidQuery(ObdPid.INTAKE_MAP, ObdTelemetryField.INTAKE_MAP),
        ObdPidQuery(ObdPid.O2_VOLTAGE_B1S1, ObdTelemetryField.O2_VOLTAGE),

        // Métriques étendues
        ext("49", null, null, ObdAlpineDecoders::pedalPercent) { s, v -> s.copy(pedalPercent = v) },
        ext("0100", "220100", "740", ObdAlpineDecoders::steeringDeg) { s, v -> s.copy(steeringAngleDeg = v) },
        ext("6082", "226082", "745", ObdAlpineDecoders::battCurrentA) { s, v -> s.copy(battCurrentA = v) },
        ext("2958", "222958", null, ObdAlpineDecoders::battSocPct) { s, v -> s.copy(battSocPct = v) },
        ext("4039", "224039", "745", ObdAlpineDecoders::battTempC) { s, v -> s.copy(battTempC = v) },
        ext("1103", "221103", null, ObdAlpineDecoders::battVoltV) { s, v -> s.copy(battVoltV = v) },
        ext("1114", "221114", null, ObdAlpineDecoders::fuelLiters) { s, v -> s.copy(fuelLiters = v) },
        ext("2004", "222004", null, ObdAlpineDecoders::torqueNm) { s, v -> s.copy(engineTorqueNm = v) },
        ext("2009p", "222009", null, ObdAlpineDecoders::atmoMbar) { s, v -> s.copy(atmoPressureMbar = v) },
        ext("223E", "22223E", null, ObdAlpineDecoders::brakeBar) { s, v -> s.copy(brakePressureBar = v) },
        ext("1278", "221278", null, ObdAlpineDecoders::oilPressureBar) { s, v -> s.copy(oilPressureBar = v) },
        ext("0B", null, null, ObdAlpineDecoders::intakePressureMbar) { s, v -> s.copy(intakePressureMbar = v) },
        ext("2C04", "222C04", null, ObdAlpineDecoders::gear) { s, v -> s.copy(gear = v.toInt()) },
        ext("2C03", "222C03", null, ObdAlpineDecoders::gear) { s, v -> s.copy(gearPre = v.toInt()) },
        ext("1106", "221106", null, ObdAlpineDecoders::intakeTempC) { s, v -> s.copy(intakeTempC = v) },
        ext("3C", null, null, ObdAlpineDecoders::catTempC) { s, v -> s.copy(catTempC = v) },
        ext("20DE", "2220DE", null, ObdAlpineDecoders::extTempC) { s, v -> s.copy(extTempC = v) },
        ext("30B2", "2230B2", null, ObdAlpineDecoders::egtC) { s, v -> s.copy(egtC = v) },
        ext("20A1", "2220A1", "7E1", ObdAlpineDecoders::gearboxOilTempC) { s, v -> s.copy(gearboxOilTempC = v) },

        // Pneus (header 745)
        ext("8009", "228009", "745", ObdAlpineDecoders::tpmsLow) { s, v -> s.copy(tpmsFL = v) },
        ext("8010", "228010", "745", ObdAlpineDecoders::tirePressureBar) { s, v -> s.copy(tirePressureFLBar = v) },
        ext("8011", "228011", "745", ObdAlpineDecoders::tireTempC) { s, v -> s.copy(tireTempFLC = v) },
        ext("8016", "228016", "745", ObdAlpineDecoders::tpmsLow) { s, v -> s.copy(tpmsFR = v) },
        ext("8017", "228017", "745", ObdAlpineDecoders::tirePressureBar) { s, v -> s.copy(tirePressureFRBar = v) },
        ext("8018", "228018", "745", ObdAlpineDecoders::tireTempC) { s, v -> s.copy(tireTempFRC = v) },
        ext("8023", "228023", "745", ObdAlpineDecoders::tpmsLow) { s, v -> s.copy(tpmsRL = v) },
        ext("8024", "228024", "745", ObdAlpineDecoders::tirePressureBar) { s, v -> s.copy(tirePressureRLBar = v) },
        ext("8025", "228025", "745", ObdAlpineDecoders::tireTempC) { s, v -> s.copy(tireTempRLC = v) },
        ext("8030", "228030", "745", ObdAlpineDecoders::tpmsLow) { s, v -> s.copy(tpmsRR = v) },
        ext("8031", "228031", "745", ObdAlpineDecoders::tirePressureBar) { s, v -> s.copy(tirePressureRRBar = v) },
        ext("8032", "228032", "745", ObdAlpineDecoders::tireTempC) { s, v -> s.copy(tireTempRRC = v) }
    )

    // ---------------------------------------------------------------------
    // Métadonnées de priorisation (tier + clé métrique) — nouvelle couche
    // utilisée par ObdPriorityPoller. Les queries existantes restent intactes.
    // ---------------------------------------------------------------------

    private data class QueryMeta(val tier: ObdPollTier, val metricKey: String? = null)

    /** Header CAN effectif — « ALL » et null sont ramenés au header moteur 7E0. */
    fun effectiveHeader(query: ObdPidQuery): String {
        val h = query.header?.uppercase().orEmpty()
        return if (h.isBlank() || h == "ALL") DEFAULT_HEADER else h
    }

    /** Adresse de réponse : +8 pour les calculateurs normalisés, +0x20 pour ceux de Renault. */
    fun responseAddress(header: String): String? {
        val request = header.toIntOrNull(16) ?: return null
        return when (request) {
            in 0x7E0..0x7E7 -> "%03X".format(request + 0x8)
            in 0x700..0x7DE -> "%03X".format(request + 0x20)
            else -> null
        }
    }

    private val metaByKey: Map<String, QueryMeta> = mapOf(
        // Capteurs dynamiques — chaque cycle
        "221102|SPEED" to QueryMeta(ObdPollTier.FAST, "speed"),
        "221201|RPM" to QueryMeta(ObdPollTier.FAST, "rpm"),
        "221117|THROTTLE" to QueryMeta(ObdPollTier.FAST, "throttle"),
        "221117|ENGINE_LOAD" to QueryMeta(ObdPollTier.FAST, "engine_load"),
        "010B|INTAKE_MAP" to QueryMeta(ObdPollTier.FAST, "intake_pressure"),
        "222C04|EXTENDED" to QueryMeta(ObdPollTier.FAST, "gear"),
        "0149|EXTENDED" to QueryMeta(ObdPollTier.FAST, "pedal"),
        "220100|EXTENDED" to QueryMeta(ObdPollTier.FAST, "steering"),
        "22223E|EXTENDED" to QueryMeta(ObdPollTier.FAST, "brake_pressure"),
        "222004|EXTENDED" to QueryMeta(ObdPollTier.FAST, "torque"),

        // Températures / pressions / énergie — tous les 3 cycles
        "221101|COOLANT" to QueryMeta(ObdPollTier.MEDIUM, "water_temp"),
        "22111F|OIL_TEMP" to QueryMeta(ObdPollTier.MEDIUM, "oil_temp"),
        "2220A1|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "gearbox_oil_temp"),
        "221278|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "oil_pressure"),
        "221106|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "intake_temp"),
        "222009|BAROMETRIC" to QueryMeta(ObdPollTier.MEDIUM, "baro"),
        "010B|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "intake_pressure"),
        "221103|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "batt_volt"),
        "226082|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "batt_current"),
        "222958|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "batt_soc"),
        "224039|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "batt_temp"),
        "221114|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "fuel_level"),
        "2220DE|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "ext_temp"),
        "222C03|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "gear_pre"),
        "222009|EXTENDED" to QueryMeta(ObdPollTier.MEDIUM, "atmo_pressure"),

        // Capteurs coûteux : 12 PIDs sur le header 745 + cata/EGT — tous les 10 cycles
        "228009|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tpms_fl"),
        "228010|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tire_press_fl"),
        "228011|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tire_temp_fl"),
        "228016|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tpms_fr"),
        "228017|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tire_press_fr"),
        "228018|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tire_temp_fr"),
        "228023|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tpms_rl"),
        "228024|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tire_press_rl"),
        "228025|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tire_temp_rl"),
        "228030|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tpms_rr"),
        "228031|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tire_press_rr"),
        "228032|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "tire_temp_rr"),
        "013C|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "cat_temp"),
        "2230B2|EXTENDED" to QueryMeta(ObdPollTier.SLOW, "egt"),
        "0114|O2_VOLTAGE" to QueryMeta(ObdPollTier.SLOW, "o2")
    )

    /** Toutes les queries du catalogue, annotées avec leur tier et leur clé métrique. */
    fun prioritizedQueries(): List<ObdPidQuery> = telemetryQueries().map { q ->
        val meta = metaByKey[q.stableKey()] ?: QueryMeta(ObdPollTier.MEDIUM, null)
        q.copy(tier = meta.tier, metricKey = meta.metricKey)
    }

    /**
     * Sélection des requêtes à exécuter.
     *
     * @param activeMetrics union des widgets affichés et des métriques du profil de logging
     *                      (clés `WidgetType.id` : "speed", "water_temp", "tire_press_fl"…).
     * @param tiers         tiers dus pour ce cycle (voir [ObdPollTier.isDue]).
     * @param header        filtre optionnel sur le header CAN (utile pour debugger/bencher).
     * @param includeCore   conserve les requêtes sans clé métrique (capteurs « cœur »).
     */
    fun queriesFor(
        activeMetrics: Set<String> = emptySet(),
        tiers: Set<ObdPollTier> = ObdPollTier.RECURRING.toSet(),
        header: String? = null,
        includeCore: Boolean = true
    ): List<ObdPidQuery> = prioritizedQueries().filter { q ->
        val key = q.metricKey
        val metricOk = (includeCore && key == null) || (key != null && key in activeMetrics)
        metricOk && q.tier in tiers && (header == null || effectiveHeader(q) == header.uppercase())
    }

    /** Identification une seule fois en début de session (avant tout polling). */
    fun startupQueries(): List<ObdPidQuery> = listOf(
        ObdPidQuery("51", ObdTelemetryField.EXTENDED, tier = ObdPollTier.ONCE, metricKey = "fuel_type"),
        ObdPidQuery("00", ObdTelemetryField.EXTENDED, tier = ObdPollTier.ONCE, metricKey = "supported_00"),
        ObdPidQuery("20", ObdTelemetryField.EXTENDED, tier = ObdPollTier.ONCE, metricKey = "supported_20"),
        ObdPidQuery("02", ObdTelemetryField.EXTENDED, "0902", tier = ObdPollTier.ONCE, metricKey = "vin")
    )

    fun allMetricKeys(): Set<String> =
        prioritizedQueries().mapNotNull { it.metricKey }.toSet()

    fun usedHeaders(): Set<String> =
        prioritizedQueries().map { effectiveHeader(it) }.toSet()
}

/**
 * Clé stable d'une requête : « <modePid>|<field> ».
 * Le champ [ObdTelemetryField] est nécessaire car `221117` sert à la fois
 * le papillon et la charge moteur, et `222009` la pression atmo et baro.
 */
fun ObdPidQuery.stableKey(): String =
    "${modeAndPid ?: "01${pidHex.uppercase()}"}|${field.name}"

/** Alias explicite utilisé par le moteur de polling pour les clés de statut. */
fun ObdPidQuery.statusKey(): String = stableKey()
