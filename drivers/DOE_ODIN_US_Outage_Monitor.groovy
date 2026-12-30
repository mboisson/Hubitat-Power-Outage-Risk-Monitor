/*
 *  DOE ODIN US Outage Monitor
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

import java.net.URLEncoder

metadata {
    definition(
        name: "DOE ODIN US Outage Monitor",
        namespace: "mboisson",
        author: "Maxime Boissonneault",
        importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/drivers/DOE_ODIN_US_Outage_Monitor.groovy"
    ) {
        capability "Sensor"
        capability "Refresh"

        attribute "nearbyActiveOutages", "number"
        attribute "nearbyAffectedCustomers", "number"
        attribute "nearbyPlannedOutages", "number"
        attribute "nextPlannedStart", "string"
        attribute "statusSummary", "string"
        attribute "lastUpdated", "string"
    }

    preferences {
        input name: "radiusKm", type: "number", title: "Search Radius Around Hub (km)", defaultValue: 25, required: true
        input name: "maxRecordAgeHours", type: "number", title: "Ignore Stale Records Older Than (hours, 0 = no limit)", defaultValue: 48, required: true
        input name: "pollInterval", type: "enum", title: "Polling Interval", options: ["15": "Every 15 Minutes", "30": "Every 30 Minutes", "60": "Every 1 Hour"], defaultValue: "30", required: true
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
        case "15": runEvery15Minutes("refresh"); break
        case "30": runEvery30Minutes("refresh"); break
        default:   runEvery1Hour("refresh"); break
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
    int radius = Math.max(1, (settings.radiusKm != null ? (settings.radiusKm as int) : 25))

    String selectClause = URLEncoder.encode("metersaffected,cause,reportedstarttime,name", "UTF-8")
    String whereClause = URLEncoder.encode("within_distance(geo_point_2d, geom'POINT(${lon} ${lat})', ${radius}km)", "UTF-8")
    String url = "https://openenergyhub.ornl.gov/api/explore/v2.1/catalog/datasets/odin-real-time-outages-county/records" +
        "?select=${selectClause}&where=${whereClause}&limit=100"

    if (logEnable) log.debug "Querying DOE ODIN US outages (${radius}km): ${url}"
    asynchttpGet("handleOdinResponse", [uri: url, timeout: 15, headers: ["Accept": "application/json"]])
}

def handleOdinResponse(resp, data) {
    if (resp.hasError()) {
        log.error "DOE ODIN API error: ${resp.getErrorMessage()}"
        return
    }

    def json = resp.getJson()
    List records = (json?.results instanceof List) ? json.results : []

    int maxAgeHours = (settings.maxRecordAgeHours != null) ? (settings.maxRecordAgeHours as int) : 48
    long cutoffMs = (maxAgeHours > 0) ? (now() - (maxAgeHours * 3600000L)) : 0L

    int activeCount = 0
    int affectedCustomers = 0
    int plannedCount = 0
    String nextPlanned = "None"

    records.each { rec ->
        if (!(rec instanceof Map)) return

        String startStr = rec.reportedstarttime?.toString()?.trim() ?: ""
        if (cutoffMs > 0 && startStr) {
            Long ts = parseIsoUtcMillis(startStr)
            if (ts != null && ts < cutoffMs) return
        }

        int meters = 0
        try {
            if (rec.metersaffected != null) meters = (rec.metersaffected as BigDecimal).intValue()
        } catch (Exception ignored) {}

        String cause = rec.cause?.toString()?.toLowerCase() ?: ""
        boolean isPlanned = cause.contains("planned") || cause.contains("scheduled") || cause.contains("maintenance") || cause.contains("upgrade")

        if (isPlanned) {
            plannedCount++
            if (startStr && (nextPlanned == "None" || startStr < nextPlanned)) {
                nextPlanned = startStr
            }
        } else {
            activeCount++
            affectedCustomers += Math.max(0, meters)
        }
    }

    String summary = "Active: ${activeCount} (${affectedCustomers} cust) | Planned: ${plannedCount}"
    sendEvent(name: "nearbyActiveOutages", value: activeCount)
    sendEvent(name: "nearbyAffectedCustomers", value: affectedCustomers)
    sendEvent(name: "nearbyPlannedOutages", value: plannedCount)
    sendEvent(name: "nextPlannedStart", value: nextPlanned)
    sendEvent(name: "statusSummary", value: summary)
    sendEvent(name: "lastUpdated", value: new Date().format("yyyy-MM-dd HH:mm", location.timeZone))

    if (logEnable) log.info "DOE ODIN Outage Monitor (${radiusKm}km): ${summary}"
}

private Long parseIsoUtcMillis(String iso) {
    if (!iso) return null
    try {
        String normalized = iso.replace("Z", "+00:00")
        if (normalized.length() >= 19) {
            String base = normalized.substring(0, 19)
            Date dt = Date.parse("yyyy-MM-dd'T'HH:mm:ss", base, TimeZone.getTimeZone("UTC"))
            return dt?.time
        }
    } catch (Exception ignored) {}
    return null
}
