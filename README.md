# Hubitat Power Outage Risk Monitor

Hubitat Elevation app and drivers that estimate 48-hour power outage risk on a virtual sensor device by combining weather forecasts, official weather alerts, and nearby utility grid outage data.

## Included Components

| Component | Type | HPM Required | Description |
| :--- | :--- | :--- | :--- |
| **Power Outage Risk Monitor** (`apps/Power_Outage_Risk_Monitor.groovy`) | App | Yes | Evaluates configured weather and utility devices using customizable factor weights and updates its managed child sensor. |
| **Power Outage Risk Virtual Sensor** (`drivers/Power_Outage_Risk_Virtual_Sensor.groovy`) | Driver | Yes | Child virtual sensor created automatically by the app to expose the risk score (`0–100`) and active threats. |
| **EC GeoMet Spatial Weather Alerts** (`drivers/EC_GeoMet_Spatial_Weather_Alerts.groovy`) | Driver | Optional | Polls Environment and Climate Change Canada's MSC GeoMet API (`api.weather.gc.ca`) around the hub's coordinates for active weather alerts. |
| **Hydro-Quebec Outage & Maintenance Monitor** (`drivers/Hydro_Quebec_Outage_Maintenance_Monitor.groovy`) | Driver | Optional | Polls Hydro-Québec's Info-pannes (`bis`) and planned interruption (`aip`) feeds within a configurable radius around the hub. |

## Virtual Sensor Attributes

The **Power Outage Risk Virtual Sensor** exposes standard and custom attributes for Rule Machine, dashboards, and external monitoring:

- `level` (`SwitchLevel`, `0–100`): Computed power outage risk score.
- `motion` (`MotionSensor`): `active` when `level >= 50` (High or Critical), `inactive` otherwise.
- `riskLevel`: `Low` (`0–24`), `Moderate` (`25–49`), `High` (`50–74`), or `Critical` (`75–100`).
- `primaryThreat`: Comma-separated list of active contributing risk factors (or `None`).
- `variable`: Human-readable summary string, e.g. `High (65/100): EC Severe: Freezing rain warning`.
- `lastUpdated`: Timestamp of the last evaluation in the hub's timezone.

Calling `refresh()` on the virtual sensor triggers the parent app to refresh all connected input devices and re-evaluate the risk score.

## Installation

### Via Hubitat Package Manager (HPM)

1. Open **Hubitat Package Manager** on your hub.
2. Search for **Power Outage Risk Monitor** (or install via **From a URL** using `https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/packageManifest.json`).
3. Select any optional regional drivers you want to install (**EC GeoMet Spatial Weather Alerts**, **Hydro-Quebec Outage & Maintenance Monitor**).
4. Create virtual devices for any optional data-source drivers you installed (set your hub's latitude/longitude under **Settings → Hub Details** first).
5. Go to **Apps → Add User App → Power Outage Risk Monitor**, select your weather and utility devices, adjust thresholds/weights if desired, and click **Done**. The app automatically creates the **Power Outage Risk Sensor** child device.

### Manual Installation

1. In Hubitat, import `apps/Power_Outage_Risk_Monitor.groovy` under **Apps Code**.
2. Import `drivers/Power_Outage_Risk_Virtual_Sensor.groovy` (and any optional drivers under `drivers/`) under **Drivers Code**.
3. Follow steps 4–5 above.

## Migrating from Pre-HPM (`namespace: "custom"`)

If you previously installed these files manually under `namespace: "custom"`, update the code namespace to `mboisson` (or reinstall via HPM) before running **HPM → Match Up** so HPM matches the app and drivers by name and namespace.

## License

Apache License 2.0 — see [LICENSE](LICENSE).
