#!/bin/sh
# Allumage/extinction d'une TV par ADB
# Usage : tv-pilote.sh on|off|status   — journal : /var/log/tv-pilote.log
# Réglages : TV_PILOTE_TV=adresse:5555 (obligatoire) et TV_PILOTE_LOG=/var/log/….log
TV=${TV_PILOTE_TV:?adresse de la TV manquante, ex. TV_PILOTE_TV=192.0.2.10:5555}; LOG=${TV_PILOTE_LOG:-/var/log/tv-pilote.log}
etat() { adb -s $TV shell dumpsys power 2>/dev/null | grep -m1 -o "mWakefulness=[A-Za-z]*" | cut -d= -f2; }
case "$1" in
  on)  want=Awake; key=WAKEUP ;;
  off) want=Asleep; key=SLEEP ;;
  status) adb connect $TV >/dev/null 2>&1; echo "TV : $(etat)"; exit 0 ;;
  *) echo "usage: $0 on|off|status"; exit 2 ;;
esac
for i in 1 2 3 4 5 6 7 8 9 10; do
  adb connect $TV >/dev/null 2>&1
  [ "$(etat)" = "$want" ] && { echo "$(date "+%F %T") $1 OK (essai $i)" >> $LOG; exit 0; }
  adb -s $TV shell input keyevent $key >/dev/null 2>&1; sleep 30
done
echo "$(date "+%F %T") $1 ÉCHEC après 10 essais" >> $LOG; exit 1
