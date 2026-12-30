/*
 *  NOAA NWS Spatial Weather Alerts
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
        name: "NOAA NWS Spatial Weather Alerts",
        namespace: "mboisson",
        author: "Maxime Boissonneault",
        importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/drivers/NOAA_NWS_Spatial_Weather_Alerts.groovy"
    ) {
        capability "Sensor"
        capability "Refresh"

        attribute "activeAlertCount", "number"
        attribute "highestSeverity", "string"   // None, Minor, Moderate, Severe, Extreme
        attribute "alertHeadline", "string"
        attribute "alertType", "string"         // warning, watch, advisory, statement
        attribute "lastUpdated", "string"
    }

    preferences {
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
    String fullUrl = "https://api.weather.gov/alerts/active?point=${lat},${lon}"

    Map params = [
        uri: fullUrl,
        timeout: 15,
        headers: [
            "User-Agent": "(Hubitat-Power-Outage-Risk-Monitor, https://github.com/mboisson/Hubitat-Power-Outage-Risk-Monitor)",
            "Accept": "application/geo+json"
        ]
    ]
    if (logEnable) log.debug "Querying NOAA NWS alerts: ${fullUrl}"
    asynchttpGet("handleNoaaResponse", params)
}

def handleNoaaResponse(resp, data) {
    if (resp.hasError()) {
        log.error "NOAA NWS API error: ${resp.getErrorMessage()}"
        return
    }

    def json = resp.getJson()
    List features = (json?.features instanceof List) ? json.features : []

    Map severityRank = ["Extreme": 4, "Severe": 3, "Moderate": 2, "Minor": 1, "None": 0]
    int count = 0
    int bestRank = -1
    String topSeverity = "None"
    String headline = "No active alerts"
    String type = "None"

    features.each { feat ->
        def props = feat?.properties
        if (!props) return

        String status = props.status?.toString() ?: "Actual"
        String msgType = props.messageType?.toString() ?: "Alert"
        if (!status.equalsIgnoreCase("Actual") || msgType.equalsIgnoreCase("Cancel")) return

        count++
        String rawSev = props.severity?.toString()?.trim() ?: "Minor"
        String sev = severityRank.containsKey(rawSev) ? rawSev : "Minor"
        String eventName = (props.event ?: props.headline ?: "Weather Alert").toString().trim()
        String lowerEvent = eventName.toLowerCase()

        String aType = "statement"
        if (lowerEvent.contains("warning") || lowerEvent.contains("emergency")) aType = "warning"
        else if (lowerEvent.contains("watch")) aType = "watch"
        else if (lowerEvent.contains("advisory")) aType = "advisory"

        int rank = severityRank[sev]
        if (rank > bestRank) {
            bestRank = rank
            topSeverity = sev
            headline = eventName
            type = aType
        }
    }

    sendEvent(name: "activeAlertCount", value: count)
    sendEvent(name: "highestSeverity", value: topSeverity)
    sendEvent(name: "alertHeadline", value: headline)
    sendEvent(name: "alertType", value: type)
    sendEvent(name: "lastUpdated", value: new Date().format("yyyy-MM-dd HH:mm", location.timeZone))

    if (logEnable) log.info "NOAA NWS Alerts: ${count} active | Severity: ${topSeverity} | Type: ${type} | ${headline}"
}
