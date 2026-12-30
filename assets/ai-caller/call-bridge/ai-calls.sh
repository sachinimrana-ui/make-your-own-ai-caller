#!/system/bin/sh
# Watches for calls for ever, on the phone itself. Started by run.cjs on the laptop after each phone restart.
for g in /sys/fs/cgroup /dev/cg2_bpf /acct; do echo $$ > $g/cgroup.procs; done 2>/dev/null # so a USB debugging restart does not end it
cd /data/local/tmp; trap "" HUP
while :; do
  [ $(wc -c < ai-calls.log) -gt 200000 ] && : > ai-calls.log
  CLASSPATH=/data/local/tmp/bridge.jar app_process / dev.aicaller.bridge.Bridge wait any 86400 phone >> ai-calls.log 2>&1 < /dev/null
  sleep 1
done
