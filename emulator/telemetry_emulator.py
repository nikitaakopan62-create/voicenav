import json
import math
import socket
import time

# Тестовая телеметрия без игры. Точки в игровых координатах (район Нюрнберга).
TARGET = ("255.255.255.255", 30000)
ROUTE = [(1845.0, 6500.0), (1900.0, 6500.0), (1900.0, 6550.0), (1845.0, 6550.0)]
DASHBOARD = {
    "speedLimit": 50,
    "fuel": 420.0,
    "fuelCapacity": 700.0,
    "gear": 6,
    "odometer": 12345.6,
    "cargo": "Тестовый груз",
    "cargoMass": 12000.0,
    "income": 1500,
    "jobSource": "Nürnberg",
    "jobDestination": "München",
    "navDistance": 5000.0,
    "navEta": 600,
    "rest": 7200,
}

sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
i, t = 0, 0.0
while True:
    a = ROUTE[i]
    b = ROUTE[(i + 1) % len(ROUTE)]
    x = a[0] + (b[0] - a[0]) * t
    z = a[1] + (b[1] - a[1]) * t
    heading = math.degrees(math.atan2(b[0] - a[0], -(b[1] - a[1]))) % 360.0
    msg = {
        "x": round(x, 3),
        "z": round(z, 3),
        "heading": round(heading, 3),
        "speed": 50.0,
        "dashboard": DASHBOARD,
    }
    sock.sendto(json.dumps(msg, ensure_ascii=False).encode("utf-8"), TARGET)
    t += 0.05
    if t >= 1.0:
        t = 0.0
        i = (i + 1) % len(ROUTE)
    time.sleep(0.5)
