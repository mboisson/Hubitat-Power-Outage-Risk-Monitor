/*
 *  Open-Meteo 48h Outage Forecast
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

metadata {
    definition(
        name: "Open-Meteo 48h Outage Forecast",
        namespace: "mboisson",
        author: "Maxime Boissonneault",
        importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/drivers/Open_Meteo_Outage_Forecast.groovy"
    ) {
        capability "Sensor"
        capability "Refresh"

        attribute "windSpeed", "number"
        attribute "windGust", "number"
        attribute "maxWindSpeed48h", "number"
        attribute "maxWindGust48h", "number"
        attribute "snowfall48h", "number"
        attribute "forecastFreezingRain", "string"
        attribute "forecastHeavySnow", "string"
        attribute "forecastThunderstorm", "string"
        attribute "weatherSummary", "string"
        attribute "lastUpdated", "string"
    }

    preferences {
        input name: "windUnit", type: "enum", title: "Wind Speed Unit", options: ["kmh": "km/h", "mph": "mph"], defaultValue: "kmh", required: true
        input name: "heavySnowCm", type: "number", title: "48h Snowfall Accumulation Threshold for Heavy Snow (cm)", defaultValue: 15, required: true
        input name: "pollInterval", type: "enum", title: "Polling Interval", options: ["30": "Every 30 Minutes", "60": "Every 1 Hour", "180": "Every 3 Hours"], defaultValue: "60", required: true
        input name: "logEnable", type: "bool", title: "Enable debug logging", defaultValue: true
    }
}

def installed() {
    updated()
}

def updated() {
    unschedule()
    if (logEnable) runIn(1800, logsOff)
    switch (pollInterval) {
        case "30":  runEvery30Minutes("refresh"); break
        case "180": runEvery3Hours("refresh"); break
        default:    runEvery1Hour("refresh"); break
    }
    refresh()
}

def logsOff() {
    device.updateSetting("logEnable", [value: "false", type: "bool"])
}

def refresh() {
    if (!location.latitude || !location.longitude) {
        log.error "Hub latitude/longitude not set in Hub Details."
        return
    }
    String lat = String.format(Locale.US, "%.4f", location.latitude as double)
    String lon = String.format(Locale.US, "%.4f", location.longitude as double)
    String unitParam = (windUnit == "mph") ? "mph" : "kmh"

    String url = "https://api.open-meteo.com/v1/forecast" +
        "?latitude=${lat}&longitude=${lon}" +
        "&hourly=wind_gusts_10m,wind_speed_10m,weather_code,snowfall" +
        "&forecast_days=3&wind_speed_unit=${unitParam}&timezone=auto"

    if (logEnable) log.debug "Querying Open-Meteo 48h forecast: ${url}"
    asynchttpGet("handleOpenMeteoResponse", [uri: url, timeout: 15])
}

def handleOpenMeteoResponse(resp, data) {
    if (resp.hasError()) {
        log.error "Open-Meteo API error: ${resp.getErrorMessage()}"
        return
    }

    def json = resp.getJson()
    def hourly = json?.hourly
    if (!hourly || !(hourly.time instanceof List)) {
        log.warn "Open-Meteo response missing hourly data."
        return
    }

    List times = hourly.time
    List gusts = (hourly.wind_gusts_10m instanceof List) ? hourly.wind_gusts_10m : []
    List speeds = (hourly.wind_speed_10m instanceof List) ? hourly.wind_speed_10m : []
    List codes = (hourly.weather_code instanceof List) ? hourly.weather_code : []
    List snows = (hourly.snowfall instanceof List) ? hourly.snowfall : []

    String nowHour = new Date().format("yyyy-MM-dd'T'HH:00", location.timeZone)
    int startIdx = times.findIndexOf { it.toString() >= nowHour }
    if (startIdx < 0) startIdx = 0
    int endIdx = Math.min(startIdx + 48, times.size())

    double curSpeed = (startIdx < speeds.size() && speeds[startIdx] != null) ? (speeds[startIdx] as double) : 0.0
    double curGust = (startIdx < gusts.size() && gusts[startIdx] != null) ? (gusts[startIdx] as double) : 0.0
    double maxSpeed = 0.0
    double maxGust = 0.0
    double totalSnow = 0.0
    boolean hasIce = false
    boolean hasSnow = false
    boolean hasStorm = false

    // WMO weather codes:
    // Freezing drizzle/rain: 56, 57, 66, 67
    // Heavy snowfall / snow showers: 75, 86
    // Thunderstorms / hail: 95, 96, 99
    Set<Integer> iceCodes = [56, 57, 66, 67] as Set
    Set<Integer> heavySnowCodes = [75, 86] as Set
    Set<Integer> stormCodes = [95, 96, 99] as Set

    for (int i = startIdx; i < endIdx; i++) {
        if (i < speeds.size() && speeds[i] != null) {
            double sp = speeds[i] as double
            if (sp > maxSpeed) maxSpeed = sp
        }
        if (i < gusts.size() && gusts[i] != null) {
            double gu = gusts[i] as double
            if (gu > maxGust) maxGust = gu
        }
        if (i < snows.size() && snows[i] != null) {
            totalSnow += (snows[i] as double)
        }
        if (i < codes.size() && codes[i] != null) {
            int c = (codes[i] as Number).intValue()
            if (iceCodes.contains(c)) hasIce = true
            if (heavySnowCodes.contains(c)) hasSnow = true
            if (stormCodes.contains(c)) hasStorm = true
        }
    }

    double snowThreshold = (settings.heavySnowCm != null) ? (settings.heavySnowCm as double) : 15.0
    if (snowThreshold > 0 && totalSnow >= snowThreshold) {
        hasSnow = true
    }

    String unitLabel = (windUnit == "mph") ? "mph" : "km/h"
    List<String> hazards = []
    if (hasIce) hazards << "Freezing Rain"
    if (hasSnow) hazards << "Heavy Snow (${String.format(Locale.US, '%.1f', totalSnow)} cm)"
    if (hasStorm) hazards << "Thunderstorm"
    String hazardText = hazards ? hazards.join(", ") : "Clear"
    String summary = "48h Peak Gust: ${Math.round(maxGust)} ${unitLabel} | ${hazardText}"

    sendEvent(name: "windSpeed", value: Math.round(curSpeed * 10) / 10.0, unit: unitLabel)
    sendEvent(name: "windGust", value: Math.round(curGust * 10) / 10.0, unit: unitLabel)
    sendEvent(name: "maxWindSpeed48h", value: Math.round(maxSpeed * 10) / 10.0, unit: unitLabel)
    sendEvent(name: "maxWindGust48h", value: Math.round(maxGust * 10) / 10.0, unit: unitLabel)
    sendEvent(name: "snowfall48h", value: Math.round(totalSnow * 10) / 10.0, unit: "cm")
    sendEvent(name: "forecastFreezingRain", value: hasIce.toString())
    sendEvent(name: "forecastHeavySnow", value: hasSnow.toString())
    sendEvent(name: "forecastThunderstorm", value: hasStorm.toString())
    sendEvent(name: "weatherSummary", value: summary)
    sendEvent(name: "lastUpdated", value: new Date().format("yyyy-MM-dd HH:mm", location.timeZone))

    if (logEnable) log.info "Open-Meteo 48h Forecast: ${summary}"
}
