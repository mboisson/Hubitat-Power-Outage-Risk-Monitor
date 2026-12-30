# Hubitat Power Outage Risk Monitor

Hubitat Elevation app and optional drivers that estimate 48-hour power outage risk (`0–100`) on a virtual sensor device by combining pluggable weather forecasts, official weather/disaster alerts, nearby utility grid outage feeds, and local UPS/power-source sensors.

Works **worldwide** with zero API keys required (using [Open-Meteo](https://open-meteo.com/) + regional/global alert feeds) and also plugs directly into existing Hubitat community weather, alert, and power-monitoring drivers.

## Included Components

| Component | Type | Region | HPM Required | Upstream Source & Description |
| :--- | :--- | :--- | :--- | :--- |
| [**Power Outage Risk Monitor**](apps/Power_Outage_Risk_Monitor.groovy) | App | Global | Yes | Evaluates configured weather, alert, utility outage, and `PowerSource` devices using customizable weights and updates its managed child sensor. |
| [**Power Outage Risk Virtual Sensor**](drivers/Power_Outage_Risk_Virtual_Sensor.groovy) | Driver | Global | Yes | Child virtual sensor created automatically by the app to expose the risk score (`0–100`) and active threats. |
| [**Open-Meteo 48h Outage Forecast**](drivers/Open_Meteo_Outage_Forecast.groovy) | Driver | **Global** (all continents) | Optional | Zero-API-key 48h forecast via [Open-Meteo API](https://open-meteo.com/en/docs) around hub lat/lon for peak wind gusts (`km/h` or `mph`), snowfall accumulation, and WMO freezing rain / heavy snow / thunderstorm codes. |
| [**GDACS Global Disaster Alerts**](drivers/GDACS_Global_Disaster_Alerts.groovy) | Driver | **Global** (Asia, South America, Africa, Australia, Oceania, worldwide) | Optional | Zero-API-key UN/EU [GDACS](https://www.gdacs.org/) ([API](https://www.gdacs.org/gdacsapi/swagger/index.html)) GeoJSON feed for active nearby tropical cyclones, floods, earthquakes, wildfires, and volcanoes. |
| [**EC GeoMet Spatial Weather Alerts**](drivers/EC_GeoMet_Spatial_Weather_Alerts.groovy) | Driver | **Canada** | Optional | Zero-API-key Environment and Climate Change Canada [MSC GeoMet API](https://api.weather.gc.ca/) spatial weather alert feed. |
| [**Hydro-Quebec Outage & Maintenance Monitor**](drivers/Hydro_Quebec_Outage_Maintenance_Monitor.groovy) | Driver | **Québec, Canada** | Optional | Zero-API-key [Hydro-Québec Info-pannes](https://pannes.hydroquebec.com/pannes/) active outage (`bis`) and planned interruption (`aip`) monitor within a configurable radius around the hub. |
| [**NOAA NWS Spatial Weather Alerts**](drivers/NOAA_NWS_Spatial_Weather_Alerts.groovy) | Driver | **USA** | Optional | Zero-API-key [NOAA / National Weather Service API](https://www.weather.gov/documentation/services-web-api) GeoJSON spatial weather alert feed. |
| [**DOE ODIN US Outage Monitor**](drivers/DOE_ODIN_US_Outage_Monitor.groovy) | Driver | **USA** | Optional | Zero-API-key U.S. Dept. of Energy / ORNL [ODIN Real-Time County Outages](https://openenergyhub.ornl.gov/explore/dataset/odin-real-time-outages-county/) feed filtered by distance around the hub. |
| [**MeteoAlarm Europe Weather Alerts**](drivers/MeteoAlarm_Europe_Weather_Alerts.groovy) | Driver | **Europe** (34 countries) | Optional | Zero-API-key [MeteoAlarm](https://meteoalarm.org/) ([Atom/CAP Feeds](https://feeds.meteoalarm.org/)) supporting 34 European countries with optional region/area filtering. |

## Supported Data Sources

| Category | Source | Region | Auth / Key |
| :--- | :--- | :--- | :--- |
| **48h Weather Forecast** | [Open-Meteo Weather Forecast API](https://open-meteo.com/en/docs) | Global | None |
| **48h Weather Forecast & Alerts** | [OpenWeatherMap API](https://openweathermap.org/api) *(via built-in or community drivers)* | Global | Free / paid API key |
| **Global Disaster Alerts** | [GDACS — Global Disaster Alert and Coordination System](https://www.gdacs.org/) ([REST/GeoJSON API](https://www.gdacs.org/gdacsapi/swagger/index.html)) | Global | None |
| **Weather Alerts** | [Environment and Climate Change Canada — MSC GeoMet](https://api.weather.gc.ca/) | Canada | None |
| **Weather Alerts** | [NOAA / National Weather Service Web API](https://www.weather.gov/documentation/services-web-api) | USA | None (`User-Agent` header) |
| **Weather Alerts** | [MeteoAlarm](https://meteoalarm.org/) ([Feeds](https://feeds.meteoalarm.org/)) | Europe (34 countries) | None |
| **Utility Outages** | [Hydro-Québec Info-pannes](https://pannes.hydroquebec.com/pannes/) | Québec, Canada | None |
| **Utility Outages** | [DOE / ORNL ODIN Real-Time Outages (OpenEnergy Hub)](https://openenergyhub.ornl.gov/explore/dataset/odin-real-time-outages-county/) | USA | None |

## Compatible Existing Hubitat Apps & Drivers

You do **not** need to install the bundled optional drivers if you already have equivalent devices on your hub. The calculator app natively supports:

- **Weather Forecasts:**
  - [OpenWeatherMap-Alerts Weather Driver](https://github.com/HubitatCommunity/OpenWeatherMap-Alerts-Weather-Driver) *(HPM — global forecasts & OWM/NWS alerts)*
  - [Weather Canada (OWM-EC)](https://github.com/dmike3/Hubitat) *(Canada forecasts & EC alerts)*
  - Hubitat's built-in **OpenWeatherMap** and **Open-Meteo** weather drivers
  - [WeatherFlow Lite (Tempest)](https://github.com/augoisms/hubitat) and [Ecowitt WiFi Gateway](https://github.com/sburke781/ecowitt) *(local weather stations)*
  - Any weather driver exposing standard wind/forecast attributes (with automatic `km/h`, `mph`, `m/s`, and `knots` unit conversion when state units are reported)
- **Weather Alerts:**
  - [NOAA Weather Alerts](https://github.com/imnotbob/Hubitat-4) *(HPM `NOAA Tile` — USA)*
  - [OpenWeatherMap-Alerts Weather Driver](https://github.com/HubitatCommunity/OpenWeatherMap-Alerts-Weather-Driver) *(`alert`, `alertTile`, `alertDescr`)*
  - Any driver publishing `highestSeverity` / `alertSeverity` / `severity` (`None`, `Minor`, `Moderate`, `Severe`, `Extreme`) and `alertHeadline` / `alert`
- **Utility Outages:**
  - Any custom driver publishing `nearbyActiveOutages`, `nearbyAffectedCustomers`, `nearbyPlannedOutages`, and `nextPlannedStart`
- **Local Hardware Power Loss (`PowerSource` capability):**
  - [Zooz ZAC38 Range Extender & Power Outage Monitor](https://github.com/jtp10181/Hubitat)
  - [Hubitat NUT UPS Monitor](https://github.com/mikee385/hubitat-nut-monitor) *(NUT / APC UPS)*
  - Ring Alarm Range Extender (built-in Hubitat driver) or any other Hubitat device implementing `capability.powerSource` (`mains` vs `battery`)

## Virtual Sensor Attributes

The **Power Outage Risk Virtual Sensor** exposes standard and custom attributes for Rule Machine, dashboards, and external monitoring:

- `level` (`SwitchLevel`, `0–100`): Computed power outage risk score.
- `motion` (`MotionSensor`): `active` when `level >= 50` (High or Critical), `inactive` otherwise.
- `riskLevel`: `Low` (`0–24`), `Moderate` (`25–49`), `High` (`50–74`), or `Critical` (`75–100`).
- `primaryThreat`: Comma-separated list of active contributing risk factors (or `None`).
- `variable`: Human-readable summary string, e.g. `High (65/100): Alert Severe: Freezing rain warning`.
- `lastUpdated`: Timestamp of the last evaluation in the hub's timezone.

Calling `refresh()` on the virtual sensor triggers the parent app to refresh all connected input devices and re-evaluate the risk score.

## Installation

### Via Hubitat Package Manager (HPM)

1. Open [Hubitat Package Manager (HPM)](https://hubitatpackagemanager.hubitatcommunity.com/) on your hub.
2. Search for **Power Outage Risk Monitor** (or install **From a URL** using `https://raw.githubusercontent.com/mboisson/Hubitat-Power-Outage-Risk-Monitor/main/packageManifest.json`).
3. Choose whichever optional global/regional drivers fit your location (none are required if you already have compatible weather/alert/UPS devices).
4. Ensure your hub's latitude and longitude are set under **Settings → Hub Details**, then create virtual devices for any optional drivers you installed.
5. Go to **Apps → Add User App → Power Outage Risk Monitor**, select your weather, alert, utility, and/or power-source devices, choose `km/h` or `mph`, adjust weights if desired, and click **Done**. The app automatically creates the **Power Outage Risk Sensor** child device.

### Manual Installation

1. In Hubitat, import `apps/Power_Outage_Risk_Monitor.groovy` under **Apps Code**.
2. Import `drivers/Power_Outage_Risk_Virtual_Sensor.groovy` (and any optional drivers under `drivers/`) under **Drivers Code**.
3. Follow steps 4–5 above.

## Upgrading from v1.0 or Pre-HPM (`namespace: "custom"`)

- **From v1.0 (`mboisson`):** Existing single-device selections (`ecDevice`, `owmDevice`, `geometDevice`, `hqDevice`) continue to be evaluated automatically; open the app and select your devices in the new multi-select sections whenever convenient.
- **From pre-HPM (`custom`):** Update the code namespace to `mboisson` (or reinstall via HPM) before running **HPM → Match Up**.

## License

Apache License 2.0 — see [LICENSE](LICENSE).
