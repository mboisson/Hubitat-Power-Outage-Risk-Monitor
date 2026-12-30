/*
 *  Hydro-Quebec Outage & Maintenance Monitor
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
        name: "Hydro-Quebec Outage & Maintenance Monitor",
        namespace: "mboisson",
        author: "Maxime Boissonneault",
        importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/drivers/Hydro_Quebec_Outage_Maintenance_Monitor.groovy"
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
        input name: "radiusKm", type: "number", title: "Search Radius Around Hub (km)", defaultValue: 15, required: true
        input name: "pollInterval", type: "enum", title: "Polling Interval", options: ["15":"Every 15 Minutes", "30":"Every 30 Minutes", "60":"Every 1 Hour"], defaultValue: "30", required: true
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

private String buildHqUrl(String fileName) {
    String sub = "pannes"
    String dom = "hydroquebec.com"
    String basePath = "/pannes/donnees/v3_0/"
    return "https://${sub}.${dom}${basePath}${fileName}"
}

def refresh() {
    if (!location.latitude || !location.longitude) {
        log.error "Hub latitude/longitude not set in Hub Details."
        return
    }

    asynchttpGet("handleActiveVersion", [uri: buildHqUrl("bisversion.json")])
    asynchttpGet("handlePlannedVersion", [uri: buildHqUrl("aipversion.json")])
}

def handleActiveVersion(resp, data) {
    if (resp.hasError()) {
        if (logEnable) log.warn "HQ active version error: ${resp.getErrorMessage()}"
        return
    }
    String ver = resp.getData()?.replaceAll('"', '')?.trim()
    if (ver) {
        asynchttpGet("handleActiveMarkers", [uri: buildHqUrl("bismarkers${ver}.json")])
    }
}

def handleActiveMarkers(resp, data) {
    if (resp.hasError()) {
        if (logEnable) log.warn "HQ active markers error: ${resp.getErrorMessage()}"
        return
    }
    def json = resp.getJson()
    List pannes = (json instanceof List) ? json : ((json instanceof Map && json.pannes instanceof List) ? json.pannes : [])

    int count = 0
    int customers = 0
    double hubLat = location.latitude as double
    double hubLon = location.longitude as double

    pannes.each { p ->
        if (!(p instanceof List)) return
        def coords = extractCoords(p, 4)
        if (coords) {
            double dist = haversineKm(hubLat, hubLon, coords[1], coords[0])
            if (dist <= (radiusKm as double)) {
                count++
                customers += (p[0] ?: 0) as int
            }
        }
    }

    state.activeCount = count
    state.affectedCustomers = customers
    publishEvents()
}

def handlePlannedVersion(resp, data) {
    if (resp.hasError()) {
        if (logEnable) log.warn "HQ planned version error: ${resp.getErrorMessage()}"
        return
    }
    String ver = resp.getData()?.replaceAll('"', '')?.trim()
    if (ver) {
        asynchttpGet("handlePlannedMarkers", [uri: buildHqUrl("aipmarkers${ver}.json")])
    }
}

def handlePlannedMarkers(resp, data) {
    if (resp.hasError()) {
        if (logEnable) log.warn "HQ planned markers error: ${resp.getErrorMessage()}"
        return
    }
    def json = resp.getJson()
    List aips = (json instanceof List) ? json : ((json instanceof Map && json.pannes instanceof List) ? json.pannes : [])

    int count = 0
    String earliest = "None"
    double hubLat = location.latitude as double
    double hubLon = location.longitude as double

    aips.each { p ->
        if (!(p instanceof List)) return
        // In AIP markers, p[0] = customers, p[2] = planned start, p[15] (last element) = "[lon, lat]"
        def coords = extractCoords(p, 15)
        if (coords) {
            double dist = haversineKm(hubLat, hubLon, coords[1], coords[0])
            if (dist <= (radiusKm as double)) {
                count++
                String startStr = p[2]?.toString()?.trim() ?: ""
                if (startStr && (earliest == "None" || startStr < earliest)) {
                    earliest = startStr
                }
            }
        }
    }

    state.plannedCount = count
    state.nextPlanned = earliest
    publishEvents()
}

private void publishEvents() {
    int act = state.activeCount ?: 0
    int cust = state.affectedCustomers ?: 0
    int plan = state.plannedCount ?: 0
    String nextP = state.nextPlanned ?: "None"

    String summary = "Active: ${act} (${cust} cust) | Planned: ${plan}"
    sendEvent(name: "nearbyActiveOutages", value: act)
    sendEvent(name: "nearbyAffectedCustomers", value: cust)
    sendEvent(name: "nearbyPlannedOutages", value: plan)
    sendEvent(name: "nextPlannedStart", value: nextP)
    sendEvent(name: "statusSummary", value: summary)
    sendEvent(name: "lastUpdated", value: new Date().format("yyyy-MM-dd HH:mm", location.timeZone))

    if (logEnable) log.info "HQ Outage Monitor (${radiusKm}km): ${summary}"
}

private List<Double> extractCoords(List row, int preferredIndex) {
    if (preferredIndex >= 0 && preferredIndex < row.size()) {
        def coords = parseCoords(row[preferredIndex]?.toString())
        if (coords) return coords
    }
    for (int i = row.size() - 1; i >= 0; i--) {
        String val = row[i]?.toString()?.trim()
        if (val && val.startsWith("[") && val.endsWith("]")) {
            def coords = parseCoords(val)
            if (coords) return coords
        }
    }
    return null
}

private List<Double> parseCoords(String raw) {
    if (!raw) return null
    String trimmed = raw.trim()
    if (!trimmed.contains(",")) return null
    def cleaned = trimmed.replaceAll("[\\[\\]\\s]", "").split(",")
    if (cleaned.size() == 2) {
        try {
            double lon = cleaned[0] as double
            double lat = cleaned[1] as double
            if (lon >= -180.0 && lon <= 180.0 && lat >= -90.0 && lat <= 90.0) {
                return [lon, lat]
            }
        } catch (Exception ignored) {}
    }
    return null
}

private double haversineKm(double lat1, double lon1, double lat2, double lon2) {
    double R = 6371.0
    double dLat = Math.toRadians(lat2 - lat1)
    double dLon = Math.toRadians(lon2 - lon1)
    double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
               Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
               Math.sin(dLon / 2) * Math.sin(dLon / 2)
    return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
}
