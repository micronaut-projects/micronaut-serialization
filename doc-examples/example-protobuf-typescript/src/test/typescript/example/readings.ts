import { Coordinates } from "./Coordinates";
import { SensorReading } from "./SensorReading";

export function reading(): SensorReading {
    return new SensorReading(
        "weather-station-7",
        1787000000000,
        -4250,                              // -4.25 °C
        [-71, -68, -74],
        new Coordinates(51507400, -127800), // London, in microdegrees
        false
    );
}
