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
    description: "Calculates 48h power outage risk with customizable factor weights.",
    category: "Convenience",
    iconUrl: "",
    iconX2Url: "",
    importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/apps/Power_Outage_Risk_Monitor.groovy"
)

preferences { page(name: "mainPage") }

def mainPage() {
    dynamicPage(name: "mainPage", title: "Power Outage Risk Configuration", install: true, uninstall: true) {
        section("Weather Forecast Devices") {
            input "ecDevice", "capability.*", title: "Weather Canada (OWM-EC) Device", required: true
            input "owmDevice", "capability.*", title: "OpenWeatherMap Device", required: false
            input "geometDevice", "capability.*", title: "EC GeoMet Spatial Alerts Device", required: false
        }
        section("Utility Grid Devices") {
            input "hqDevice", "capability.*", title: "Hydro-Quebec Outage Monitor Device", required: false
        }
        section("Thresholds & Logging") {
            input "windThreshold", "number", title: "High Wind / Gust Threshold (km/h)", defaultValue: 65, required: true
            input "logEnable", "bool", title: "Enable debug logging", defaultValue: true
        }
        section("Factor Weights: Utility Grid (Points)", hideable: true, hidden: true) {
            input "weightHqPerOutage", "number", title: "Points per Nearby Active Outage", defaultValue: 15, required: true
            input "weightHqPer50Cust", "number", title: "Extra Points per 50 Affected Customers", defaultValue: 1, required: true
            input "weightHqMaxActive", "number", title: "Max Cap for Nearby Active Outages", defaultValue: 60, required: true
            input "weightHqPlanned", "number", title: "Nearby Planned Maintenance Weight", defaultValue: 45, required: true
        }
        section("Factor Weights: Official EC Alerts (Points)", hideable: true, hidden: true) {
            input "weightEcIce", "number", title: "Freezing Rain / Ice Storm / Extreme Alert", defaultValue: 75, required: true
            input "weightEcSevere", "number", title: "Severe Warning (Wind, Winter Storm, Blizzard)", defaultValue: 65, required: true
            input "weightEcModerate", "number", title: "Moderate Alert (Watch, Advisory)", defaultValue: 40, required: true
            input "weightEcMinor", "number", title: "Minor Alert / Special Weather Statement", defaultValue: 25, required: true
        }
        section("Factor Weights: 48h Forecasts (Points)", hideable: true, hidden: true) {
            input "weightWindBase", "number", title: "Base Points When Wind Exceeds Threshold", defaultValue: 15, required: true
            input "weightWindPerKmh", "decimal", title: "Extra Points per km/h Above Threshold", defaultValue: 1.0, required: true
            input "weightWindMax", "number", title: "Max Cap for Forecast Wind Speed", defaultValue: 35, required: true
            input "weightForecastIce", "number", title: "48h Freezing Rain / Ice Pellets Forecast", defaultValue: 35, required: true
            input "weightForecastSnow", "number", title: "48h Heavy Snow / Blizzard Forecast", defaultValue: 25, required: true
            input "weightForecastStorm", "number", title: "48h Thunderstorm Forecast", defaultValue: 25, required: true
            input "forecastOverlapFactor", "decimal", title: "Forecast Multiplier When EC Warning Active (0.0 - 1.0)", defaultValue: 0.5, required: true
        }
    }
}

def installed() { initialize() }
def updated() { unsubscribe(); unschedule(); initialize() }

def initialize() {
    createChildDevice()
    [ecDevice, owmDevice, geometDevice, hqDevice].findAll { it != null }.each { dev ->
        dev.getSupportedAttributes().each { attr -> subscribe(dev, attr.name, "evaluateRisk") }
    }
    runEvery1Hour("evaluateRisk")
    evaluateRisk()
}

private void createChildDevice() {
    def dni = "outage-risk-sensor-${app.id}"
    if (!getChildDevice(dni)) {
        addChildDevice("mboisson", "Power Outage Risk Virtual Sensor", dni, [name: "Power Outage Risk Sensor", isComponent: true])
    }
}

def refreshAll() {
    if (logEnable) log.info "Force-refreshing all connected weather and utility devices..."
    [ecDevice, owmDevice, geometDevice, hqDevice].findAll { it != null }.each { dev ->
        if (dev.hasCommand("refresh")) dev.refresh()
    }
    evaluateRisk()
    runIn(5, "evaluateRisk")
}

def evaluateRisk(evt = null) {
    double score = 0
    List<String> threats = []

    double wHqOutage  = (settings.weightHqPerOutage != null) ? (settings.weightHqPerOutage as double) : 15.0
    double wHqCust    = (settings.weightHqPer50Cust != null) ? (settings.weightHqPer50Cust as double) : 1.0
    double wHqMax     = (settings.weightHqMaxActive != null) ? (settings.weightHqMaxActive as double) : 60.0
    double wHqPlanned = (settings.weightHqPlanned != null) ? (settings.weightHqPlanned as double) : 45.0
    double wEcIce     = (settings.weightEcIce != null) ? (settings.weightEcIce as double) : 75.0
    double wEcSevere  = (settings.weightEcSevere != null) ? (settings.weightEcSevere as double) : 65.0
    double wEcMod     = (settings.weightEcModerate != null) ? (settings.weightEcModerate as double) : 40.0
    double wEcMinor   = (settings.weightEcMinor != null) ? (settings.weightEcMinor as double) : 25.0
    double wWindBase  = (settings.weightWindBase != null) ? (settings.weightWindBase as double) : 15.0
    double wWindKmh   = (settings.weightWindPerKmh != null) ? (settings.weightWindPerKmh as double) : 1.0
    double wWindMax   = (settings.weightWindMax != null) ? (settings.weightWindMax as double) : 35.0
    double wFcIce     = (settings.weightForecastIce != null) ? (settings.weightForecastIce as double) : 35.0
    double wFcSnow    = (settings.weightForecastSnow != null) ? (settings.weightForecastSnow as double) : 25.0
    double wFcStorm   = (settings.weightForecastStorm != null) ? (settings.weightForecastStorm as double) : 25.0
    double fcOverlap  = (settings.forecastOverlapFactor != null) ? (settings.forecastOverlapFactor as double) : 0.5

    if (hqDevice) {
        int activeOutages = (hqDevice.currentValue("nearbyActiveOutages") ?: 0) as int
        int affectedCust = (hqDevice.currentValue("nearbyAffectedCustomers") ?: 0) as int
        int plannedOutages = (hqDevice.currentValue("nearbyPlannedOutages") ?: 0) as int
        if (activeOutages > 0 && wHqMax > 0) {
            score += Math.min(wHqMax, (activeOutages * wHqOutage) + ((affectedCust / 50.0) * wHqCust))
            threats << "HQ Active Outages Nearby (${activeOutages}, ${affectedCust} cust)"
        }
        if (plannedOutages > 0 && wHqPlanned > 0) {
            score += wHqPlanned
            threats << "HQ Planned Maintenance (${hqDevice.currentValue('nextPlannedStart')})"
        }
    }

    double ecAlertScore = 0
    String ecAlertLabel = ""
    if (geometDevice) {
        int alertCount = (geometDevice.currentValue("activeAlertCount") ?: 0) as int
        String sev = geometDevice.currentValue("highestSeverity")?.toString() ?: "None"
        String headline = geometDevice.currentValue("alertHeadline")?.toString() ?: ""
        if (alertCount > 0 && sev != "None") {
            String lowerHead = headline.toLowerCase()
            if (sev == "Extreme" || lowerHead.contains("freezing rain") || lowerHead.contains("ice storm")) ecAlertScore = wEcIce
            else if (sev == "Severe") ecAlertScore = wEcSevere
            else if (sev == "Moderate") ecAlertScore = wEcMod
            else ecAlertScore = wEcMinor
            ecAlertLabel = "EC ${sev}: ${headline}"
        }
    }

    if (ecDevice) {
        String alertText = getJoinedAttrString(
            ecDevice,
            ["alert", "alertTitle", "alertSummary", "alerts", "weatherAlert", "warning", "alert_title"],
            true
        )
        if (alertText) {
            String lowerAlert = alertText.toLowerCase()
            double rssScore = wEcMinor
            String rssLabel = "EC Alert: ${alertText.take(40)}"
            if (lowerAlert.contains("freezing rain") || lowerAlert.contains("ice storm")) { rssScore = wEcIce; rssLabel = "EC Freezing Rain Warning" }
            else if (lowerAlert.contains("wind") || lowerAlert.contains("hurricane") || lowerAlert.contains("tornado") || lowerAlert.contains("blizzard") || lowerAlert.contains("winter storm")) { rssScore = wEcSevere; rssLabel = "EC Severe Warning" }
            else if (lowerAlert.contains("watch") || lowerAlert.contains("advisory") || lowerAlert.contains("snowfall") || lowerAlert.contains("thunderstorm")) { rssScore = wEcMod; rssLabel = "EC Watch / Advisory" }
            else if (lowerAlert.contains("special weather statement")) { rssScore = wEcMinor; rssLabel = "EC Special Weather Statement" }
            if (rssScore > ecAlertScore) { ecAlertScore = rssScore; ecAlertLabel = rssLabel }
        }
    }

    if (ecAlertScore > 0) { score += ecAlertScore; threats << ecAlertLabel }

    double maxWindObserved = 0
    boolean hasForecastIce = false, hasForecastSnow = false, hasForecastStorm = false
    [ecDevice, owmDevice].findAll { it != null }.each { dev ->
        double devWind = getMaxNumericAttr(dev, ["wind", "windSpeed", "wind_speed", "windGust", "wind_gust", "forecastWindSpeed", "tomorrowWindSpeed", "dayAfterTomorrowWindSpeed", "wind_gust_1", "wind_gust_2"])
        if (devWind > maxWindObserved) maxWindObserved = devWind
        String fw = getJoinedAttrString(dev, [
            "weather", "forecast", "forecast_text", "condition_text", "weatherSummary",
            "dailySummary", "dailysummary", "weatherTile",
            "tomorrowWeather", "dayAfterTomorrowWeather", "weather_1", "weather_2",
            "myTile", "threedayTile"
        ]).toLowerCase()
        if (fw.contains("freezing rain") || fw.contains("sleet") || fw.contains("ice pellets")) hasForecastIce = true
        if (fw.contains("heavy snow") || fw.contains("blizzard")) hasForecastSnow = true
        if (fw.contains("thunderstorm")) hasForecastStorm = true
    }

    if (maxWindObserved >= windThreshold && wWindMax > 0) {
        score += Math.min(wWindMax, wWindBase + ((maxWindObserved - windThreshold) * wWindKmh))
        threats << "High Winds (${Math.round(maxWindObserved)} km/h)"
    }

    double forecastScale = (ecAlertScore >= 50) ? fcOverlap : 1.0
    if (hasForecastIce && wFcIce > 0) { score += (wFcIce * forecastScale); threats << "48h Freezing Rain Forecast" }
    if (hasForecastSnow && wFcSnow > 0) { score += (wFcSnow * forecastScale); threats << "48h Heavy Snow Forecast" }
    if (hasForecastStorm && wFcStorm > 0) { score += (wFcStorm * forecastScale); threats << "48h Thunderstorm Forecast" }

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

private String getJoinedAttrString(dev, List<String> names, boolean ignoreNoAlert = false) {
    List<String> parts = []
    for (String n : names) {
        def val = dev.currentValue(n)
        if (val != null) {
            String s = val.toString().trim()
            if (!s) continue
            if (ignoreNoAlert) {
                String lower = s.toLowerCase()
                if (lower == "none" || lower == "null" || lower == "n/a" || lower.contains("no alerts") || lower.contains("no current alerts")) {
                    continue
                }
            }
            parts << s
        }
    }
    return parts.unique().join(" | ")
}

private double getMaxNumericAttr(dev, List<String> names) {
    double maxVal = 0
    for (String n : names) {
        def val = dev.currentValue(n)
        if (val != null) {
            try {
                double num = val.toString().replaceAll("[^0-9.]", "") as double
                if (num > maxVal) maxVal = num
            } catch (Exception ignored) {}
        }
    }
    return maxVal
}
