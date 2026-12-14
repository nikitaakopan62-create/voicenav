import json, socket, time
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
route = [[55.7558, 37.6173], [55.7600, 37.6173], [55.7600, 37.6230], [55.7640, 37.6230]]
i, f = 0, 0.0
while True:
    a, b = route[i], route[i + 1]; heading = 0 if b[1] == a[1] else 90
    msg = {"lat": a[0] + (b[0] - a[0]) * f, "lon": a[1] + (b[1] - a[1]) * f, "heading": heading, "speed": 60.0, "route": route}
    s.sendto(json.dumps(msg).encode(), ("255.255.255.255", 30000)); f += 0.02
    if f >= 1: f = 0.0; i = i + 1 if i < len(route) - 2 else 0
    time.sleep(0.5)
