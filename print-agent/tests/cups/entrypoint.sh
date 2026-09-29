#!/bin/sh
# cupsd on 127.0.0.1:$CUPS_PORT (host networking, so a random port keeps concurrent runs apart)
# and its own socket, two queues: `ok` prints to /printed, `fail` is always out of labels.
# Debian's stock cupsd.conf is kept -- its access rules and its default policy, including which job
# attributes are private -- so the agent is tested against what a real install answers. Only the
# listeners change. Never run this outside the container: it rewrites /etc/cups/cupsd.conf.
set -eu
: "${CUPS_PORT:?}"
sed -i -e '/^Listen /d' -e '/^Port /d' -e 's/^LogLevel .*/LogLevel warn/' -e 's/^Browsing .*/Browsing No/' \
  /etc/cups/cupsd.conf
printf 'Listen 127.0.0.1:%s\nListen /run/cups/cups.sock\nWebInterface No\n' "$CUPS_PORT" >> /etc/cups/cupsd.conf
mkdir -p /run/cups
/usr/sbin/cupsd
for _ in $(seq 1 100); do lpstat -r >/dev/null 2>&1 && break; sleep 0.1; done
lpadmin -p ok -E -v taldro-ok:/ -m raw -o printer-error-policy=abort-job
lpadmin -p fail -E -v taldro-fail:/ -m raw -o printer-error-policy=stop-printer
echo ready
exec tail -F /var/log/cups/error_log
