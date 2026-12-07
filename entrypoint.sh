#!/bin/sh
# Prepares the ZFS pool that backs every database, then starts the service.
#
# The pool lives in a single file under /data (SHADESQL_POOL_SIZE, default 20G)
# and is reused when the container restarts. ZFS needs the kernel module on the
# host and /dev/zfs inside the container (privileged: true in compose). Without
# it the service falls back to directory copies, so snapshot and fork still work
# but lose the copy-on-write sharing.
set -eu

DATA="${SHADESQL_DATA_DIR:-/data}"
mkdir -p "$DATA/logs" "$DATA/run" "$DATA/sessions"
chown postgres:postgres "$DATA/logs" "$DATA/run"

if [ -e /dev/zfs ] && command -v zpool >/dev/null 2>&1; then
  IMG="$DATA/shadesql.img"
  if ! zpool list shadesql >/dev/null 2>&1; then
    if [ ! -f "$IMG" ]; then
      echo "ShadeSQL: creating ${SHADESQL_POOL_SIZE:-20G} ZFS image at $IMG"
      truncate -s "${SHADESQL_POOL_SIZE:-20G}" "$IMG"
    fi
    # ZFS cannot open a file by a path that only exists in the container's mount
    # namespace (a Docker named volume). Export the file as a loop device, which
    # the kernel can address by device, and use that as the vdev.
    LOOP=$(losetup -j "$IMG" 2>/dev/null | head -1 | cut -d: -f1)
    if [ -z "$LOOP" ]; then
      LOOP=$(losetup --find --show "$IMG") || {
        echo "ShadeSQL: cannot attach a loop device to $IMG" >&2
        exit 1
      }
    fi
    echo "ShadeSQL: ZFS vdev $LOOP -> $IMG"
    if ! zpool import -f -d /dev shadesql >/dev/null 2>&1; then
      zpool create -f -O mountpoint="$DATA/pool" shadesql "$LOOP"
    fi
  fi
  if ! zpool list shadesql >/dev/null 2>&1; then
    echo "ShadeSQL: ZFS is present but the pool could not be imported or created" >&2
    exit 1
  fi
  # A pool stays imported across container restarts, but its mounts belong to
  # the old mount namespace. Reset the mountpoint, clear stale mount state and
  # mount the datasets into this one.
  zfs set mountpoint="$DATA/pool" shadesql
  zfs unmount -a >/dev/null 2>&1 || true
  if ! zfs mount -a; then
    echo "ShadeSQL: cannot mount the ZFS datasets. The container needs privileged" >&2
    echo "ShadeSQL: mode (or at least SYS_ADMIN, /dev/loop-control and an" >&2
    echo "ShadeSQL: unconfined AppArmor profile)." >&2
    exit 1
  fi
  if ! mountpoint -q "$DATA/pool"; then
    echo "ShadeSQL: $DATA/pool is not a ZFS mount after zfs mount -a" >&2
    exit 1
  fi
  export SHADESQL_STORAGE=zfs
  zfs create -p shadesql/shades >/dev/null 2>&1 || true
  zfs create -p shadesql/archive >/dev/null 2>&1 || true
  mkdir -p "$DATA/pool/shades" "$DATA/pool/archive"
  echo "ShadeSQL: storage backend zfs (pool shadesql)"
else
  export SHADESQL_STORAGE=copy
  mkdir -p "$DATA/copy/shades" "$DATA/copy/snapshots" "$DATA/copy/archive"
  echo "ShadeSQL: storage backend copy (no ZFS: host needs the kernel module and /dev/zfs)"
fi

exec java -jar /app/shadesql.jar
