/*
 *  Power Outage Risk Monitor
 *  Project URL: https://github.com/mboisson/Hubitat-Power-Outage-Risk-Monitor
 *  Copyright 2026 Maxime Boissonneault
 *
 *  Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 *  in compliance with the License. You may obtain a copy of the License at:
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 *  for the specific language governing permissions and limitations under the License.
 */

definition(
    name: "Power Outage Risk Monitor",
    namespace: "mboisson",
    author: "Maxime Boissonneault",
    description: "Calculates 48h power outage risk from pluggable global weather forecasts, official weather/disaster alerts, utility outage feeds, and local power sensors.",
    category: "Convenience",
    iconUrl: "",
    iconX2Url: "",
    importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/apps/Power_Outage_Risk_Monitor.groovy"
)

preferences { page(name: "mainPage") }

def mainPage() {
    String unitLabel = (settings.windUnit == "mph") ? "mph" : "km/h"
    dynamicPage(name: "mainPage", title: "Power Outage Risk Configuration", install: true, uninstall: true) {
        section("Weather Forecast Devices (Optional)") {
            paragraph "Select one or more weather forecast devices (e.g., Open-Meteo 48h Outage Forecast, OpenWeatherMap-Alerts, built-in OpenWeatherMap/Open-Meteo, Weather Canada OWM-EC, Tempest, Ecowitt)."
            input "weatherDevices", "capability.*", title: "Weather Forecast Devices", multiple: true, required: false
        }
        section("Official Weather & Disaster Alert Devices (Optional)") {
            paragraph "Select one or more spatial/regional alert devices (e.g., EC GeoMet, NOAA/NWS, MeteoAlarm Europe, GDACS Global, or existing NOAA Weather Alerts / OWM-Alerts devices)."
            input "alertDevices", "capability.*", title: "Weather / Hazard Alert Devices", multiple: true, required: false
        }
        section("Utility Grid Outage Devices (Optional)") {
            paragraph "Select one or more utility outage monitor devices (e.g., Hydro-Quebec Outage Monitor, DOE ODIN US Outage Monitor, or compatible drivers exposing nearbyActiveOutages / nearbyAffectedCustomers)."
            input "utilityDevices", "capability.*", title: "Utility Outage Monitor Devices", multiple: true, required: false
        }
        section("Local Power Source / UPS Sensors (Optional)") {
            paragraph "Select optional mains/battery sensors (e.g., Zooz ZAC38, Ring Alarm Range Extender, NUT/APC UPS) to elevate risk immediately when grid power drops to battery."
            input "powerSourceDevices", "capability.powerSource", title: "Power Source / UPS Devices", multiple: true, required: false
        }
        section("Thresholds, Units & Logging") {
            input "windUnit", "enum", title: "Wind Speed Unit", options: ["kmh": "km/h", "mph": "mph"], defaultValue: "kmh", required: true, submitOnChange: true
            input "windThreshold", "number", title: "High Wind / Gust Threshold (${unitLabel})", defaultValue: 65, required: true
            input "logEnable", "bool", title: "Enable debug/info logging", defaultValue: true
        }
        section("Factor Weights: Utility Grid & Local Power (Points)", hideable: true, hidden: true) {
            input "weightHqPerOutage", "number", title: "Points per Nearby Active Outage", defaultValue: 15, required: true
            input "weightHqPer50Cust", "number", title: "Extra Points per 50 Affected Customers", defaultValue: 1, required: true
            input "weightHqMaxActive", "number", title: "Max Cap for Nearby Active Outages", defaultValue: 60, required: true
            input "weightHqPlanned", "number", title: "Nearby Planned Maintenance Weight", defaultValue: 45, required: true
            input "weightPowerOnBattery", "number", title: "Local Power Source on Battery Weight", defaultValue: 100, required: true
        }
        section("Factor Weights: Official Weather & Disaster Alerts (Points)", hideable: true, hidden: true) {
            input "weightEcIce", "number", title: "Extreme Alert / Freezing Rain / Ice Storm / Hurricane / Cyclone / Earthquake", defaultValue: 75, required: true
            input "weightEcSevere", "number", title: "Severe Warning (Wind, Winter Storm, Blizzard, Flood, Wildfire)", defaultValue: 65, required: true
            input "weightEcModerate", "number", title: "Moderate Alert (Watch, Advisory, Yellow Warning)", defaultValue: 40, required: true
            input "weightEcMinor", "number", title: "Minor Alert / Special Weather Statement", defaultValue: 25, required: true
        }
        section("Factor Weights: 48h Forecasts (Points)", hideable: true, hidden: true) {
            input "weightWindBase", "number", title: "Base Points When Wind Exceeds Threshold", defaultValue: 15, required: true
            input "weightWindPerKmh", "decimal", title: "Extra Points per ${unitLabel} Above Threshold", defaultValue: 1.0, required: true
            input "weightWindMax", "number", title: "Max Cap for Forecast Wind Speed", defaultValue: 35, required: true
            input "weightForecastIce", "number", title: "48h Freezing Rain / Ice Pellets Forecast", defaultValue: 35, required: true
            input "weightForecastSnow", "number", title: "48h Heavy Snow / Blizzard Forecast", defaultValue: 25, required: true
            input "weightForecastStorm", "number", title: "48h Thunderstorm Forecast", defaultValue: 25, required: true
            input "forecastOverlapFactor", "decimal", title: "Forecast Multiplier When Severe Alert Active (0.0 - 1.0)", defaultValue: 0.5, required: true
        }
    }
}

def installed() { initialize() }
def updated() { unsubscribe(); unschedule(); initialize() }

def initialize() {
    createChildDevice()
    getAllInputDevices().each { dev ->
        dev.getSupportedAttributes().each { attr -> subscribe(dev, attr.name, "scheduleEvaluateRisk") }
    }
    runEvery1Hour("evaluateRisk")
    evaluateRisk()
}

def scheduleEvaluateRisk(evt = null) {
    if (evt?.name == "powerSource") {
        unschedule("runDebouncedEvaluation")
        evaluateRisk(evt)
        return
    }
    runIn(2, "runDebouncedEvaluation", [overwrite: true])
}

def runDebouncedEvaluation() {
    evaluateRisk()
}

private void createChildDevice() {
    def dni = "outage-risk-sensor-${app.id}"
    if (!getChildDevice(dni)) {
        addChildDevice("mboisson", "Power Outage Risk Virtual Sensor", dni, [name: "Power Outage Risk Sensor", isComponent: true])
    }
}

private List getAllWeatherDevices() {
    return collectUniqueDevices([weatherDevices, ecDevice, owmDevice])
}

private List getAllAlertDevices() {
    return collectUniqueDevices([alertDevices, geometDevice])
}

private List getAllUtilityDevices() {
    return collectUniqueDevices([utilityDevices, hqDevice])
}

private List getAllPowerSourceDevices() {
    return collectUniqueDevices([powerSourceDevices])
}

private List getAllInputDevices() {
    return collectUniqueDevices([
        weatherDevices, alertDevices, utilityDevices, powerSourceDevices,
        ecDevice, owmDevice, geometDevice, hqDevice
    ])
}

private List collectUniqueDevices(List sources) {
    Map byId = [:]
    sources.each { src ->
        if (src == null) return
        if (src instanceof Collection) {
            src.each { d -> if (d != null) byId[d.id.toString()] = d }
        } else {
            byId[src.id.toString()] = src
        }
    }
    return byId.values().toList()
}

def refreshAll() {
    if (logEnable) log.info "Force-refreshing all connected weather, alert, utility, and power devices..."
    getAllInputDevices().each { dev ->
        if (dev.hasCommand("refresh")) dev.refresh()
    }
    evaluateRisk()
    runIn(5, "runDebouncedEvaluation", [overwrite: true])
}

def evaluateRisk(evt = null) {
    double score = 0
    List<String> threats = []

    String targetWindUnit = (settings.windUnit == "mph") ? "mph" : "kmh"
    String windUnitLabel = (targetWindUnit == "mph") ? "mph" : "km/h"
    double wThreshold = (settings.windThreshold != null) ? (settings.windThreshold as double) : 65.0

    double wHqOutage  = (settings.weightHqPerOutage != null) ? (settings.weightHqPerOutage as double) : 15.0
    double wHqCust    = (settings.weightHqPer50Cust != null) ? (settings.weightHqPer50Cust as double) : 1.0
    double wHqMax     = (settings.weightHqMaxActive != null) ? (settings.weightHqMaxActive as double) : 60.0
    double wHqPlanned = (settings.weightHqPlanned != null) ? (settings.weightHqPlanned as double) : 45.0
    double wPowerBatt = (settings.weightPowerOnBattery != null) ? (settings.weightPowerOnBattery as double) : 100.0
    double wEcIce     = (settings.weightEcIce != null) ? (settings.weightEcIce as double) : 75.0
    double wEcSevere  = (settings.weightEcSevere != null) ? (settings.weightEcSevere as double) : 65.0
    double wEcMod     = (settings.weightEcModerate != null) ? (settings.weightEcModerate as double) : 40.0
    double wEcMinor   = (settings.weightEcMinor != null) ? (settings.weightEcMinor as double) : 25.0
    double wWindBase  = (settings.weightWindBase != null) ? (settings.weightWindBase as double) : 15.0
    double wWindPer   = (settings.weightWindPerKmh != null) ? (settings.weightWindPerKmh as double) : 1.0
    double wWindMax   = (settings.weightWindMax != null) ? (settings.weightWindMax as double) : 35.0
    double wFcIce     = (settings.weightForecastIce != null) ? (settings.weightForecastIce as double) : 35.0
    double wFcSnow    = (settings.weightForecastSnow != null) ? (settings.weightForecastSnow as double) : 25.0
    double wFcStorm   = (settings.weightForecastStorm != null) ? (settings.weightForecastStorm as double) : 25.0
    double fcOverlap  = (settings.forecastOverlapFactor != null) ? (settings.forecastOverlapFactor as double) : 0.5

    // 1. Local Power Source / UPS Sensors
    List<String> batterySensors = []
    getAllPowerSourceDevices().each { dev ->
        String ps = dev.currentValue("powerSource")?.toString()?.trim()?.toLowerCase() ?: ""
        if (ps == "battery" || ps == "dc") {
            batterySensors << dev.displayName
        }
    }
    if (batterySensors && wPowerBatt > 0) {
        score += wPowerBatt
        threats << "Local Power on Battery (${batterySensors.join(', ')})"
    }

    // 2. Utility Grid Outage Monitors (Hydro-Quebec, DOE ODIN US, or compatible)
    int totalActiveOutages = 0
    int totalAffectedCust = 0
    int totalPlannedOutages = 0
    String earliestPlanned = ""
    getAllUtilityDevices().each { dev ->
        int activeOutages = safeInt(dev.currentValue("nearbyActiveOutages"))
        int affectedCust = safeInt(dev.currentValue("nearbyAffectedCustomers"))
        int plannedOutages = safeInt(dev.currentValue("nearbyPlannedOutages"))
        if (activeOutages > 0) {
            totalActiveOutages += activeOutages
            totalAffectedCust += affectedCust
        }
        if (plannedOutages > 0) {
            totalPlannedOutages += plannedOutages
            String nextStart = dev.currentValue("nextPlannedStart")?.toString()?.trim() ?: ""
            if (nextStart && nextStart.toLowerCase() != "none") {
                if (!earliestPlanned || nextStart < earliestPlanned) earliestPlanned = nextStart
            }
        }
    }
    if (totalActiveOutages > 0 && wHqMax > 0) {
        score += Math.min(wHqMax, (totalActiveOutages * wHqOutage) + ((totalAffectedCust / 50.0) * wHqCust))
        threats << "Grid Active Outages Nearby (${totalActiveOutages}, ${totalAffectedCust} cust)"
    }
    if (totalPlannedOutages > 0 && wHqPlanned > 0) {
        score += wHqPlanned
        threats << (earliestPlanned ? "Grid Planned Maintenance (${earliestPlanned})" : "Grid Planned Maintenance (${totalPlannedOutages})")
    }

    // 3. Official Weather & Disaster Alerts (Alert devices + alert attributes on Weather devices)
    double alertScore = 0
    String alertLabel = ""

    List alertCandidates = collectUniqueDevices([getAllAlertDevices(), getAllWeatherDevices()])
    alertCandidates.each { dev ->
        // 3a. Structured CAP / spatial alert attributes (EC GeoMet, NOAA/NWS, MeteoAlarm, GDACS, NOAA Tile, etc.)
        String sev = getFirstAttrString(dev, ["highestSeverity", "alertSeverity", "severity"])
        int alertCount = safeInt(dev.currentValue("activeAlertCount"))
        String headline = stripHtml(getFirstAttrString(dev, ["alertHeadline", "alertTitle", "alert", "alertDescription", "alertDescr"]))

        if (sev && !sev.equalsIgnoreCase("none") && !sev.equalsIgnoreCase("unknown")) {
            // If activeAlertCount attribute exists on this device and is 0, skip stale severity
            boolean hasCountAttr = (dev.currentValue("activeAlertCount") != null)
            if (!hasCountAttr || alertCount > 0) {
                String lowerHead = headline.toLowerCase()
                String normSev = sev.trim().toLowerCase()
                double devScore = 0
                if (normSev == "extreme" || normSev == "red" || isExtremeHazardText(lowerHead)) {
                    devScore = wEcIce
                } else if (normSev == "severe" || normSev == "orange") {
                    devScore = wEcSevere
                } else if (normSev == "moderate" || normSev == "yellow") {
                    devScore = wEcMod
                } else if (normSev == "minor" || normSev == "green") {
                    devScore = wEcMinor
                }
                if (devScore > alertScore) {
                    alertScore = devScore
                    String labelHead = headline ? headline.take(60) : dev.displayName
                    alertLabel = "Alert ${sev}: ${labelHead}"
                }
            }
        }

        // 3b. Text-based alert attributes (OWM-Alerts, Weather Canada OWM-EC, NOAA Tile, etc.)
        String alertText = stripHtml(getJoinedAttrString(
            dev,
            ["alert", "alertTitle", "alertSummary", "alertDescr", "alertDescription", "alertTile", "Alerts", "alerts", "weatherAlert", "warning", "alert_title"],
            true
        ))
        if (alertText) {
            String lowerAlert = alertText.toLowerCase()
            double textScore = wEcMinor
            String textLabel = "Weather Alert: ${alertText.take(50)}"
            if (isExtremeHazardText(lowerAlert)) {
                textScore = wEcIce
                textLabel = "Extreme Weather Alert: ${alertText.take(45)}"
            } else if (isSevereAlertText(lowerAlert)) {
                textScore = wEcSevere
                textLabel = "Severe Weather Warning: ${alertText.take(45)}"
            } else if (lowerAlert.contains("watch") || lowerAlert.contains("advisory") || lowerAlert.contains("snowfall") || lowerAlert.contains("thunderstorm") || lowerAlert.contains("veille") || lowerAlert.contains("avertissement") || lowerAlert.contains("yellow")) {
                textScore = wEcMod
                textLabel = "Weather Watch / Advisory: ${alertText.take(45)}"
            } else if (lowerAlert.contains("special weather statement") || lowerAlert.contains("bulletin météorologique spécial")) {
                textScore = wEcMinor
                textLabel = "Special Weather Statement"
            }
            if (textScore > alertScore) {
                alertScore = textScore
                alertLabel = textLabel
            }
        }
    }

    if (alertScore > 0) {
        score += alertScore
        threats << alertLabel
    }

    // 4. 48h Weather Forecasts (Wind + Ice/Snow/Thunderstorm)
    double maxWindObserved = 0
    boolean hasForecastIce = false
    boolean hasForecastSnow = false
    boolean hasForecastStorm = false

    getAllWeatherDevices().each { dev ->
        double devWind = getMaxWindSpeed(dev, [
            "maxWindGust48h", "maxWindSpeed48h",
            "wind", "windSpeed", "wind_speed", "windGust", "wind_gust",
            "forecastWindSpeed", "tomorrowWindSpeed", "dayAfterTomorrowWindSpeed",
            "wind_gust_1", "wind_gust_2"
        ], targetWindUnit)
        if (devWind > maxWindObserved) maxWindObserved = devWind

        // Structured 48h hazard flags (e.g., Open-Meteo 48h Outage Forecast)
        if (isTruthyAttr(dev, "forecastFreezingRain")) hasForecastIce = true
        if (isTruthyAttr(dev, "forecastHeavySnow")) hasForecastSnow = true
        if (isTruthyAttr(dev, "forecastThunderstorm")) hasForecastStorm = true

        // Text-based forecast attributes across Weather Canada, OWM, OWM-Alerts, Open-Meteo, etc.
        String fw = stripHtml(getJoinedAttrString(dev, [
            "weather", "forecast", "forecast_text", "forecast_text1", "forecast_text2",
            "condition_text", "weatherSummary", "dailySummary", "dailysummary",
            "weatherTile", "tomorrowWeather", "dayAfterTomorrowWeather",
            "weather_1", "weather_2", "myTile", "threedayTile", "threedayfcstTile"
        ])).toLowerCase()

        if (fw.contains("freezing rain") || fw.contains("freezing drizzle") || fw.contains("sleet") || fw.contains("ice pellets") || fw.contains("verglas") || fw.contains("pluie verglaçante")) {
            hasForecastIce = true
        }
        if (fw.contains("heavy snow") || fw.contains("blizzard") || fw.contains("neige abondante")) {
            hasForecastSnow = true
        }
        if (fw.contains("thunderstorm") || fw.contains("orage") || fw.contains("tropical storm") || fw.contains("cyclone") || fw.contains("typhoon") || fw.contains("hurricane")) {
            hasForecastStorm = true
        }
    }

    if (maxWindObserved >= wThreshold && wWindMax > 0) {
        score += Math.min(wWindMax, wWindBase + ((maxWindObserved - wThreshold) * wWindPer))
        threats << "High Winds (${Math.round(maxWindObserved)} ${windUnitLabel})"
    }

    double forecastScale = (alertScore >= 50) ? fcOverlap : 1.0
    if (hasForecastIce && wFcIce > 0) { score += (wFcIce * forecastScale); threats << "48h Freezing Rain Forecast" }
    if (hasForecastSnow && wFcSnow > 0) { score += (wFcSnow * forecastScale); threats << "48h Heavy Snow Forecast" }
    if (hasForecastStorm && wFcStorm > 0) { score += (wFcStorm * forecastScale); threats << "48h Thunderstorm / Storm Forecast" }

    int finalScore = Math.min(100, Math.round(score) as int)
    String level = (finalScore >= 75) ? "Critical" : (finalScore >= 50) ? "High" : (finalScore >= 25) ? "Moderate" : "Low"
    String primaryThreat = threats ? threats.unique().join(", ") : "None"

    if (logEnable) log.info "Power Outage Risk: ${level} (${finalScore}/100) | Threats: ${primaryThreat}"

    def child = getChildDevice("outage-risk-sensor-${app.id}")
    if (child) {
        child.sendEvent(name: "level", value: finalScore)
        child.sendEvent(name: "motion", value: (finalScore >= 50) ? "active" : "inactive")
        child.sendEvent(name: "riskLevel", value: level)
        child.sendEvent(name: "primaryThreat", value: primaryThreat)
        child.sendEvent(name: "variable", value: "${level} (${finalScore}/100): ${primaryThreat}")
        child.sendEvent(name: "lastUpdated", value: new Date().format("yyyy-MM-dd HH:mm", location.timeZone))
    }
}

private boolean isExtremeHazardText(String lower) {
    return lower.contains("freezing rain") || lower.contains("ice storm") || lower.contains("verglas") ||
           lower.contains("hurricane") || lower.contains("typhoon") || lower.contains("cyclone") ||
           lower.contains("tornado") || lower.contains("earthquake")
}

private boolean isSevereAlertText(String lower) {
    return lower.contains("wind") || lower.contains("blizzard") || lower.contains("winter storm") ||
           lower.contains("severe thunderstorm") || lower.contains("tropical storm") ||
           lower.contains("flood") || lower.contains("wildfire") || lower.contains("forest fire") ||
           lower.contains("storm surge") || lower.contains("orange") || lower.contains("warning")
}

private boolean isTruthyAttr(dev, String attrName) {
    def val = dev.currentValue(attrName)
    if (val == null) return false
    String s = val.toString().trim().toLowerCase()
    return (s == "true" || s == "yes" || s == "1")
}

private int safeInt(def val) {
    if (val == null) return 0
    try {
        return (val as BigDecimal).intValue()
    } catch (Exception ignored) {
        return 0
    }
}

private String stripHtml(String raw) {
    if (!raw) return ""
    return raw.replaceAll("<[^>]*>", " ").replaceAll("&nbsp;", " ").replaceAll("\\s+", " ").trim()
}

private String getFirstAttrString(dev, List<String> names) {
    for (String n : names) {
        def val = dev.currentValue(n)
        if (val != null) {
            String s = val.toString().trim()
            if (s) return s
        }
    }
    return ""
}

private String getJoinedAttrString(dev, List<String> names, boolean ignoreNoAlert = false) {
    List<String> parts = []
    for (String n : names) {
        def val = dev.currentValue(n)
        if (val != null) {
            String s = val.toString().trim()
            if (!s) continue
            if (ignoreNoAlert) {
                String lower = stripHtml(s).toLowerCase()
                if (!lower || lower == "none" || lower == "null" || lower == "n/a" ||
                    lower.contains("no alerts") || lower.contains("no current alerts") ||
                    lower.contains("no active alerts") || lower.contains("no weather alerts")) {
                    continue
                }
            }
            parts << s
        }
    }
    return parts.unique().join(" | ")
}

private double getMaxWindSpeed(dev, List<String> names, String targetUnit) {
    double maxVal = 0
    for (String n : names) {
        def st = dev.currentState(n)
        def val = (st != null) ? st.value : dev.currentValue(n)
        if (val != null) {
            try {
                String cleaned = val.toString().replaceAll("[^0-9.]", "")
                if (!cleaned) continue
                double num = cleaned as double
                String srcUnit = st?.unit?.toString()?.trim()?.toLowerCase() ?: ""
                num = convertWindSpeed(num, srcUnit, targetUnit)
                if (num > maxVal) maxVal = num
            } catch (Exception ignored) {}
        }
    }
    return maxVal
}

private double convertWindSpeed(double val, String srcUnit, String targetUnit) {
    if (!srcUnit) return val
    double kmh = val
    if (srcUnit.contains("mph") || srcUnit.contains("mi/h")) {
        kmh = val * 1.60934
    } else if (srcUnit.contains("m/s") || srcUnit == "ms") {
        kmh = val * 3.6
    } else if (srcUnit.contains("kn") || srcUnit.contains("kt")) {
        kmh = val * 1.852
    } else if (!srcUnit.contains("km")) {
        return val
    }
    return (targetUnit == "mph") ? (kmh / 1.60934) : kmh
}
