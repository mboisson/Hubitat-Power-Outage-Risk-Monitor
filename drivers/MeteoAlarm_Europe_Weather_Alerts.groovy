/*
 *  MeteoAlarm Europe Weather Alerts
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

import groovy.transform.Field

@Field static final Map<String, String> METEOALARM_COUNTRIES = [
    "austria": "Austria",
    "belgium": "Belgium",
    "bulgaria": "Bulgaria",
    "croatia": "Croatia",
    "cyprus": "Cyprus",
    "czechia": "Czechia",
    "denmark": "Denmark",
    "estonia": "Estonia",
    "finland": "Finland",
    "france": "France",
    "germany": "Germany",
    "greece": "Greece",
    "hungary": "Hungary",
    "iceland": "Iceland",
    "ireland": "Ireland",
    "italy": "Italy",
    "latvia": "Latvia",
    "lithuania": "Lithuania",
    "luxembourg": "Luxembourg",
    "malta": "Malta",
    "moldova": "Moldova",
    "montenegro": "Montenegro",
    "netherlands": "Netherlands",
    "norway": "Norway",
    "poland": "Poland",
    "portugal": "Portugal",
    "romania": "Romania",
    "serbia": "Serbia",
    "slovakia": "Slovakia",
    "slovenia": "Slovenia",
    "spain": "Spain",
    "sweden": "Sweden",
    "switzerland": "Switzerland",
    "united-kingdom": "United Kingdom"
]

metadata {
    definition(
        name: "MeteoAlarm Europe Weather Alerts",
        namespace: "mboisson",
        author: "Maxime Boissonneault",
        importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/drivers/MeteoAlarm_Europe_Weather_Alerts.groovy"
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
        input name: "country", type: "enum", title: "European Country (MeteoAlarm Feed)", options: METEOALARM_COUNTRIES, defaultValue: "france", required: true
        input name: "regionFilter", type: "text", title: "Region / Area Filter (optional, comma-separated, e.g. Paris, Haute-Savoie)", required: false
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
    String slug = (settings.country && METEOALARM_COUNTRIES.containsKey(settings.country)) ? settings.country : "france"
    String fullUrl = "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-${slug}"

    if (logEnable) log.debug "Querying MeteoAlarm Atom feed: ${fullUrl}"
    asynchttpGet("handleMeteoAlarmResponse", [
        uri: fullUrl,
        timeout: 20,
        headers: ["User-Agent": "Hubitat-Power-Outage-Risk-Monitor/1.1"]
    ])
}

def handleMeteoAlarmResponse(resp, data) {
    if (resp.hasError()) {
        log.error "MeteoAlarm API error: ${resp.getErrorMessage()}"
        return
    }

    def feed
    try {
        feed = resp.getXml()
    } catch (Exception ignored) {
        try {
            String xmlText = resp.getData()
            if (xmlText) feed = parseXML(xmlText)
        } catch (Exception e) {
            log.error "MeteoAlarm XML parse error: ${e.message}"
            return
        }
    }
    if (!feed) {
        log.warn "MeteoAlarm returned empty or unparseable XML response."
        return
    }

    List<String> filters = []
    if (settings.regionFilter) {
        settings.regionFilter.toString().split(",").each { token ->
            String t = token.trim().toLowerCase()
            if (t) filters << t
        }
    }

    long nowMs = now()
    Map severityRank = ["Extreme": 4, "Severe": 3, "Moderate": 2, "Minor": 1, "None": 0]
    int count = 0
    int bestRank = -1
    String topSeverity = "None"
    String headline = "No active alerts"
    String type = "None"

    def entries = feed.children().findAll { it.name() == "entry" }
    entries.each { entry ->
        String status = childText(entry, "status") ?: "Actual"
        if (!status.equalsIgnoreCase("Actual")) return

        String expiresStr = childText(entry, "expires")
        if (expiresStr) {
            Long expMs = parseIsoUtcMillis(expiresStr)
            if (expMs != null && expMs < nowMs) return
        }

        String areaDesc = childText(entry, "areaDesc")
        String title = childText(entry, "title")
        String eventName = childText(entry, "event") ?: title ?: "Weather Alert"

        if (filters) {
            String searchable = "${areaDesc} ${title}".toLowerCase()
            boolean matched = filters.any { f -> searchable.contains(f) }
            if (!matched) return
        }

        count++
        String rawSev = childText(entry, "severity")
        String lowerTitle = "${title} ${eventName}".toLowerCase()

        String sev = "Minor"
        if (rawSev.equalsIgnoreCase("Extreme") || lowerTitle.contains("red ")) {
            sev = "Extreme"
        } else if (rawSev.equalsIgnoreCase("Severe") || lowerTitle.contains("orange ")) {
            sev = "Severe"
        } else if (rawSev.equalsIgnoreCase("Moderate") || lowerTitle.contains("yellow ")) {
            sev = "Moderate"
        } else if (rawSev.equalsIgnoreCase("Minor")) {
            sev = "Minor"
        }

        String aType = "warning"
        if (lowerTitle.contains("watch")) aType = "watch"
        else if (lowerTitle.contains("advisory")) aType = "advisory"
        else if (lowerTitle.contains("statement")) aType = "statement"

        int rank = severityRank[sev]
        if (rank > bestRank) {
            bestRank = rank
            topSeverity = sev
            headline = areaDesc ? "${eventName} (${areaDesc})" : eventName
            type = aType
        }
    }

    sendEvent(name: "activeAlertCount", value: count)
    sendEvent(name: "highestSeverity", value: topSeverity)
    sendEvent(name: "alertHeadline", value: headline)
    sendEvent(name: "alertType", value: type)
    sendEvent(name: "lastUpdated", value: new Date().format("yyyy-MM-dd HH:mm", location.timeZone))

    if (logEnable) log.info "MeteoAlarm (${country}): ${count} active | Severity: ${topSeverity} | ${headline}"
}

private String childText(def node, String localName) {
    def match = node.children().find { it.name() == localName }
    return match ? match.text().trim() : ""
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
