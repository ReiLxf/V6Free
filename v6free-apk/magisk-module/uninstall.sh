#!/system/bin/sh
MODDIR=${0%/*}

# Remove routes, firewall rules, workers, tunnel, and the old controller before
# Magisk deletes this module directory.
sh "$MODDIR/v6brain.sh" --cleanup >/dev/null 2>&1
exit 0
