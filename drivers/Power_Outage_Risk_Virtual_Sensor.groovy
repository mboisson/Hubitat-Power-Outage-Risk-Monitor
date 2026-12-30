/*
 *  Power Outage Risk Virtual Sensor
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
        name: "Power Outage Risk Virtual Sensor",
        namespace: "mboisson",
        author: "Maxime Boissonneault",
        importUrl: "https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/drivers/Power_Outage_Risk_Virtual_Sensor.groovy"
    ) {
        capability "Sensor"
        capability "SwitchLevel"
        capability "MotionSensor"
        capability "Refresh"

        attribute "variable", "string"
        attribute "riskLevel", "string"
        attribute "primaryThreat", "string"
        attribute "lastUpdated", "string"
    }
}

def installed() {
    sendEvent(name: "level", value: 0)
    sendEvent(name: "motion", value: "inactive")
    sendEvent(name: "riskLevel", value: "Low")
    sendEvent(name: "primaryThreat", value: "None")
    sendEvent(name: "variable", value: "Low (0/100): None")
}

def setLevel(value, duration = null) {
    int lvl = Math.max(0, Math.min(100, value as int))
    sendEvent(name: "level", value: lvl)
}

def refresh() {
    log.info "Manual refresh requested on Power Outage Risk Sensor..."
    parent?.refreshAll()
}
