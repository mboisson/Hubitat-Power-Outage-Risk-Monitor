/*
 *  EC GeoMet Spatial Weather Alerts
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
        name: "EC GeoMet Spatial Weather Alerts",
        namespace: "mboisson",
        author: "Maxime Boissonneault",
        importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/drivers/EC_GeoMet_Spatial_Weather_Alerts.groovy"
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

def refresh() {
    if (!location.latitude || !location.longitude) {
        log.error "Hub latitude/longitude not set in Hub Details."
        return
    }
    double lat = location.latitude as double
    double lon = location.longitude as double
    double delta = 0.05
    String bbox = "${lon - delta},${lat - delta},${lon + delta},${lat + delta}"

    String host = "api.weather.gc.ca"
    String path = "/collections/weather-alerts/items"
    String query = "f=json&lang=en&bbox=${bbox}"
    String fullUrl = "https://${host}${path}?${query}"

    if (logEnable) log.debug "Querying MSC GeoMet alerts: ${fullUrl}"
    asynchttpGet("handleGeoMetResponse", [uri: fullUrl])
}

def handleGeoMetResponse(resp, data) {
    if (resp.hasError()) {
        log.error "MSC GeoMet API error: ${resp.getErrorMessage()}"
        return
    }

    def json = resp.getJson()
    def features = json?.features ?: []

    int count = features.size()
    String topSeverity = "None"
    String headline = "No active alerts"
    String type = "None"

    def severityRank = ["Extreme": 4, "Severe": 3, "Moderate": 2, "Minor": 1, "None": 0]
    int bestRank = -1

    features.each { feat ->
        def props = feat?.properties
        if (props) {
            String aType = (props.alert_type ?: props.type ?: "statement").toString().toLowerCase()
            String colour = (props.risk_colour_en ?: props.risk_colour ?: "").toString().toLowerCase()
            String impact = (props.impact_en ?: props.impact ?: "").toString().toLowerCase()
            String name = (props.alert_name_en ?: props.name ?: props.event_en ?: props.headline ?: "Weather Alert").toString()

            // Determine standardized severity from EC risk_colour, alert_type, and impact
            String sev = "Minor"
            if (colour == "red" || impact == "extreme") {
                sev = "Extreme"
            } else if (colour == "orange" || aType == "warning" || impact == "high") {
                sev = "Severe"
            } else if (colour == "yellow" || aType == "watch" || aType == "advisory") {
                sev = "Moderate"
            }

            int rank = severityRank.containsKey(sev) ? severityRank[sev] : 1
            if (rank > bestRank) {
                bestRank = rank
                topSeverity = sev
                headline = name
                type = aType
            }
        }
    }

    sendEvent(name: "activeAlertCount", value: count)
    sendEvent(name: "highestSeverity", value: topSeverity)
    sendEvent(name: "alertHeadline", value: headline)
    sendEvent(name: "alertType", value: type)
    sendEvent(name: "lastUpdated", value: new Date().format("yyyy-MM-dd HH:mm", location.timeZone))

    if (logEnable) log.info "MSC GeoMet Alerts: ${count} active | Severity: ${topSeverity} | Type: ${type} | ${headline}"
}
