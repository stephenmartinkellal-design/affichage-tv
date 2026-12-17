#!/usr/bin/env python3
"""Pilote d'allumage d'une TV — à lancer chaque minute (cron) sur un ordinateur toujours allumé du même réseau.

Lit sur la TV (ADB, appli Affichage TV) la section « power » de la config :
  {"enabled": true, "days": "12345", "on": "07:00", "off": "19:00", "request": {"id": …, "action": "on"|"off"}}
- Ordre manuel (request) pas encore traité → exécuté une fois.
- Sinon, si l'état prévu par la programmation a changé depuis le dernier passage → appliqué.
  (On n'agit qu'aux changements : une mise en veille manuelle tient jusqu'à la prochaine heure prévue.)
Renvoie à la TV un compte rendu (POWER_REPORT), affiché dans l'admin web.
Allumer / éteindre : /usr/local/bin/tv-pilote.sh on|off.  Journal : /var/log/tv-pilote.log
"""
import datetime, json, os, re, subprocess, sys, time

# Une instance par TV : adresse, état et journal par variables d'environnement (voir cron.d-tv-pilote).
TV = os.environ["TV_PILOTE_TV"]
DIR = os.environ.get("TV_PILOTE_DIR", "/var/lib/tv-pilote")
CACHE, STATE = DIR + "/config.json", DIR + "/etat.json"
LOG = os.environ.get("TV_PILOTE_LOG", "/var/log/tv-pilote.log")


def log(m):
    with open(LOG, "a") as f:
        f.write(time.strftime("%F %T ") + m + "\n")


def adb(*args, timeout=40):
    return subprocess.run(["adb", "-s", TV, "shell", *args], capture_output=True, text=True, timeout=timeout).stdout


def broadcast(action, extra=""):
    return adb("am broadcast -n app.affichagetv/.AdbReceiver -a app.affichagetv." + action + extra)


def load(path, default):
    try:
        with open(path) as f:
            return json.load(f)
    except Exception:
        return default


def save(path, data):
    with open(path + ".tmp", "w") as f:
        json.dump(data, f)
    os.replace(path + ".tmp", path)


def scheduled(pw, now):
    """'on' ou 'off' selon la programmation, ou None si elle est désactivée."""
    if not pw.get("enabled", True):
        return None
    day = str(now.isoweekday())
    m = now.hour * 60 + now.minute
    a = int(pw["on"][:2]) * 60 + int(pw["on"][3:])
    b = int(pw["off"][:2]) * 60 + int(pw["off"][3:])
    if a == b:
        return "on" if day in pw.get("days", "") else "off"
    if a < b:
        inside = a <= m < b and day in pw.get("days", "")
    else:  # plage qui passe minuit : le jour coché est celui de l'allumage
        yday = str((now - datetime.timedelta(days=1)).isoweekday())
        inside = (m >= a and day in pw.get("days", "")) or (m < b and yday in pw.get("days", ""))
    return "on" if inside else "off"


def apply(action, why):
    ok = subprocess.run(["/usr/local/bin/tv-pilote.sh", action], timeout=400).returncode == 0
    word = "allumage" if action == "on" else "mise en veille"
    msg = "%s %s (%s) %s" % (time.strftime("%d/%m %H:%M"), word, why, "OK" if ok else "ÉCHEC")
    log("pilote : " + msg)
    return ok, msg


def main():
    os.makedirs(DIR, exist_ok=True)
    subprocess.run(["adb", "connect", TV], capture_output=True, timeout=20)
    out = broadcast("GET_CONFIG")
    m = re.search(r'data="(.*)"\s*$', out.strip(), re.S)
    if m:
        cfg = json.loads(m.group(1))
        save(CACHE, cfg)
    else:
        cfg = load(CACHE, None)  # TV injoignable : on garde la dernière config connue
        if cfg is None:
            return
    pw = dict({"enabled": True, "days": "12345", "on": "07:00", "off": "19:00"}, **(cfg.get("power") or {}))
    st = load(STATE, {})
    report = ""

    req = pw.get("request") or {}
    if req.get("id") and req.get("id") != st.get("requestId") and req.get("action") in ("on", "off"):
        st["requestId"] = req["id"]
        save(STATE, st)
        if time.time() * 1000 - req["id"] < 3600 * 1000:  # un ordre de plus d'une heure n'est plus d'actualité
            ok, report = apply(req["action"], "manuel")
    else:
        want = scheduled(pw, datetime.datetime.now())
        if want is not None and want != st.get("scheduled"):
            ok, report = apply(want, "programmé")
            if ok:
                st["scheduled"] = want
                save(STATE, st)
        elif want is None:
            st.pop("scheduled", None)
            save(STATE, st)

    broadcast("POWER_REPORT", (" --es msg '" + report.replace("'", "") + "'") if report else "")


if __name__ == "__main__":
    try:
        main()
    except Exception as e:  # ne jamais bloquer le cron
        log("pilote : erreur " + repr(e))
        sys.exit(1)
