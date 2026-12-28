#!/system/bin/sh
# Records CPU, GPU, RAM and swap twice a second while a game runs. Reads only.
# Run:  su -c sh /sdcard/Download/bgmi-log.sh      then play for 5 minutes
S=${1:-300}; O=/sdcard/Download/bgmi-log.txt
{ uname -v; getprop ro.build.version.incremental; getprop ro.build.date; grep -E 'MemTotal|SwapTotal' /proc/meminfo
echo "time | cpu kHz per cluster | gpu load/block/idle | gpu freq | swapin swapout majfault (totals) | MemAvail SwapFree kB | mem stall | io stall | skin/cpu temps"; } > $O
trap 'exit 0' INT
end=$(( $(date +%s) + S ))
while [ "$(date +%s)" -lt $end ]; do
  f=$(cat /sys/devices/system/cpu/cpufreq/policy*/scaling_cur_freq 2>/dev/null | tr '\n' ' ')
  u=$(cat /sys/kernel/ged/hal/gpu_utilization 2>/dev/null); g=$(cat /sys/kernel/ged/hal/current_freqency 2>/dev/null)
  v=$(awk '/^(pswpin|pswpout|pgmajfault) /{printf "%s ",$2}' /proc/vmstat)
  m=$(awk '/^(MemAvailable|SwapFree):/{printf "%s ",$2}' /proc/meminfo)
  p=$(sed -n 's/^full .*total=//p' /proc/pressure/memory 2>/dev/null); i=$(sed -n 's/^full .*total=//p' /proc/pressure/io 2>/dev/null)
  t=$(cat /sys/class/thermal/thermal_zone[0-3]/temp 2>/dev/null | tr '\n' ' ')
  echo "$(date +%H:%M:%S.%N | cut -c1-10) | $f| $u | $g | $v| $m| $p | $i | $t" >> $O
  sleep 0.5
done &
logcat -b main,system,crash -T 1 -v threadtime > /sdcard/Download/bgmi-logcat.txt & L=$!
wait %1; kill $L; echo "done: bgmi-log.txt + bgmi-logcat.txt in Download"
