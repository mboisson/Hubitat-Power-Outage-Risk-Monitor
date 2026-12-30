/*
 *  GDACS Global Disaster Alerts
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
        name: "GDACS Global Disaster Alerts",
        namespace: "mboisson",
        author: "Maxime Boissonneault",
        importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/drivers/GDACS_Global_Disaster_Alerts.groovy"
    ) {
        capability "Sensor"
        capability "Refresh"

        attribute "activeAlertCount", "number"
        attribute "highestSeverity", "string"   // None, Minor, Moderate, Severe, Extreme
        attribute "alertHeadline", "string"
        attribute "alertType", "string"         // cyclone, flood, earthquake, wildfire, volcano
        attribute "nearestEventKm", "number"
        attribute "lastUpdated", "string"
    }

    preferences {
        input name: "radiusKm", type: "number", title: "Search Radius Around Hub (km)", defaultValue: 300, required: true
        input name: "includeGreen", type: "bool", title: "Include Green (Minor) Alerts", defaultValue: false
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
    String fullUrl = "https://www.gdacs.org/gdacsapi/api/events/geteventlist/EVENTS4APP"
    if (logEnable) log.debug "Querying GDACS global alerts: ${fullUrl}"
    asynchttpGet("handleGdacsResponse", [
        uri: fullUrl,
        timeout: 20,
        headers: ["User-Agent": "Hubitat-Power-Outage-Risk-Monitor/1.1", "Accept": "application/json"]
    ])
}

def handleGdacsResponse(resp, data) {
    if (resp.hasError()) {
        log.error "GDACS API error: ${resp.getErrorMessage()}"
        return
    }

    def json = resp.getJson()
    List features = (json?.features instanceof List) ? json.features : []

    double hubLat = location.latitude as double
    double hubLon = location.longitude as double
    double maxDistKm = (settings.radiusKm != null) ? (settings.radiusKm as double) : 300.0

    Map typeLabels = [
        "TC": "cyclone",
        "FL": "flood",
        "EQ": "earthquake",
        "WF": "wildfire",
        "VO": "volcano"
    ]
    Map severityRank = ["Extreme": 4, "Severe": 3, "Moderate": 2, "Minor": 1, "None": 0]

    int count = 0
    int bestRank = -1
    double nearestKm = -1.0
    String topSeverity = "None"
    String headline = "No active alerts"
    String type = "None"

    features.each { feat ->
        def props = feat?.properties
        if (!props) return

        String isCurrent = props.iscurrent?.toString()?.toLowerCase() ?: "false"
        if (isCurrent != "true") return

        String evType = props.eventtype?.toString()?.toUpperCase() ?: ""
        if (!typeLabels.containsKey(evType)) return

        String level = props.alertlevel?.toString()?.toLowerCase() ?: ""
        String sev
        if (level == "red") {
            sev = "Extreme"
        } else if (level == "orange") {
            sev = "Severe"
        } else if (level == "green" && settings.includeGreen) {
            sev = "Minor"
        } else {
            return
        }

        boolean inBbox = false
        if (feat.bbox instanceof List && feat.bbox.size() >= 4) {
            try {
                double minLon = feat.bbox[0] as double
                double minLat = feat.bbox[1] as double
                double maxLon = feat.bbox[2] as double
                double maxLat = feat.bbox[3] as double
                if (hubLon >= minLon && hubLon <= maxLon && hubLat >= minLat && hubLat <= maxLat) {
                    inBbox = true
                }
            } catch (Exception ignored) {}
        }

        Double distKm = null
        def coords = feat?.geometry?.coordinates
        if (coords instanceof List && coords.size() >= 2) {
            try {
                double evLon = coords[0] as double
                double evLat = coords[1] as double
                distKm = haversineKm(hubLat, hubLon, evLat, evLon)
            } catch (Exception ignored) {}
        }

        if (!inBbox && (distKm == null || distKm > maxDistKm)) return

        count++
        double effDist = inBbox ? 0.0 : distKm
        if (nearestKm < 0 || effDist < nearestKm) nearestKm = effDist

        int rank = severityRank[sev]
        if (rank > bestRank) {
            bestRank = rank
            topSeverity = sev
            String evName = (props.name ?: props.description ?: "GDACS ${typeLabels[evType]}").toString().trim()
            String distNote = (distKm != null) ? " (${Math.round(distKm)} km)" : ""
            headline = "${evName}${distNote}"
            type = typeLabels[evType]
        }
    }

    sendEvent(name: "activeAlertCount", value: count)
    sendEvent(name: "highestSeverity", value: topSeverity)
    sendEvent(name: "alertHeadline", value: headline)
    sendEvent(name: "alertType", value: type)
    sendEvent(name: "nearestEventKm", value: (nearestKm >= 0) ? Math.round(nearestKm) : -1, unit: "km")
    sendEvent(name: "lastUpdated", value: new Date().format("yyyy-MM-dd HH:mm", location.timeZone))

    if (logEnable) log.info "GDACS Global Alerts (${maxDistKm}km): ${count} active | Severity: ${topSeverity} | ${headline}"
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
