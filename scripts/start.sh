#!/bin/busybox sh
# shellcheck shell=sh
#
# Container entrypoint: decides how the JVM heap is sized, then hands over to the application.
#
# There is ONE memory figure a deployment states, and everything the JVM is given is derived from it: the
# heap, and the off-heap buffer budget an upload is read into. That figure is the container's memory limit
# (deploy.resources.limits.memory), or MAX_MEMORY_SIZE when a deployment states one explicitly - no JVM
# flag has to be hand-written to move either of them, and the two cannot drift apart.
#
# The heap FOLLOWS THE CONTAINER'S MEMORY LIMIT (-XX:MaxRAMPercentage), so the limit docker-compose.yml
# sets is the single knob and nothing has to be kept in sync with it. This script exists for the
# one case a percentage cannot express: no limit at all. The JVM then resolves that percentage against
# TOTAL HOST RAM, which on the reference host meant a 15.7 GB max heap, a 9.4 GB max young gen, and G1
# growing eden to 1.7 GB and committing 2.8 GB to hold a 433 MB live set - 3.1 GB of RSS that never
# came back. An unlimited container is therefore capped to the same ~1.33 GB heap the default memory limit
# produces.
#
# There is NO JVM flag for "cap only when unlimited", which is the whole reason a shell runs here, and
# the two flags that look like one are not. -XX:MaxRAM REPLACES the detected memory rather than being
# min'd with it (measured: -XX:MaxRAM=512g yields a 332 GiB heap on a 62 GiB machine), so setting it
# unconditionally would override a SMALLER cgroup limit and get the container OOM-killed - and it is
# deprecated as of JDK 26 besides. A bare -Xmx has the same override problem in both directions. So the
# two cases are simply given different flags: a percentage when there is a limit to take a percentage
# OF, and an absolute size when there is not.
#
# Run by the image's ENTRYPOINT as `busybox sh /app/start.sh`. Interpreted by busybox's ash applet -
# the runtime image is distroless and has no /bin/sh - so keep this POSIX, with no bashisms.

set -eu

# Above this, a value is how cgroup v1 spells "unlimited" (9223372036854771712) rather than a real
# budget. 1 TiB: far beyond any sane limit for this application, far below the sentinel.
UNLIMITED_ABOVE='1099511627776'
# Fraction of the container's memory given to the heap when there IS a limit. The remaining 35% is not
# spare: it is metaspace, the code cache, thread stacks and the collector's own structures.
HEAP_PERCENT='65'
# Absolute heap used when there is NOT. The maximum is HEAP_PERCENT of the memory limit the compose files
# set on the `diurnal` service (deploy.resources.limits.memory, 2G - so 65% of 2g), which is where that
# budget is configured unless MAX_MEMORY_SIZE states one. An unlimited deployment therefore tops out at
# the same heap the documented limited one does.
#
FALLBACK_HEAP_MAX='1330m'

# The initial (and minimum) heap, on every branch: the heap starts small and grows towards its maximum only
# as it is needed. Starting it AT the maximum is what made an idle deployment hold ~1.2 GB: G1 fills the heap
# it has committed before collecting, and never returned it, although only ~75 MB was live after a collection.
# Measured under the same load on a 2g limit, RSS peaked at 811 MB rather than 1201 MB, with the same latency
# and boot time.
HEAP_MIN='64m'
# How G1 gives a burst's memory back. It only resizes the heap at the end of a collection cycle, and an idle
# application never triggers one, so a cycle is requested once this long (in milliseconds) passes without any
# collection. G1 only checks once per interval, so it can take up to twice that. The free ratios then bound
# how much spare heap it keeps: at the JVM's defaults (40/70) the same cycle returned almost nothing, whereas
# with these the RSS above fell from 811 MB to 443 MB.
IDLE_GC_INTERVAL_MS='60000'
MIN_HEAP_FREE_PERCENT='30'
MAX_HEAP_FREE_PERCENT='50'

# The budget assumed when nothing states one, matching the memory limit the compose files set, so an
# unlimited deployment derives every figure below exactly as the documented limited one does.
FALLBACK_BUDGET_BYTES='2147483648'
# The smallest budget worth honouring (256 MiB). Below it the heap share is too small to boot into, so
# MAX_MEMORY_SIZE is ignored with a warning rather than quietly producing a JVM that cannot start.
MIN_BUDGET_BYTES='268435456'
# The share of the budget given to the off-heap buffers (see MaxDirectMemorySize below), as a divisor
# rather than a percentage so the default lands on the round figure this shipped with: 2 GiB / 8 is
# exactly 256m. Floored, so a small deployment keeps that same 256m rather than dropping below it.
DIRECT_MEMORY_DIVISOR='8'
DIRECT_MEMORY_MIN_MB='256'
BYTES_PER_MEGABYTE='1048576'

# Bytes for a size written the way every other MAX_* setting in this application is: a number, optionally
# suffixed K/M/G, binary as Quarkus' own MemorySize reads it. Empty output means "not a size", which every
# caller treats as "ignore what was given" rather than guessing at it.
size_in_bytes() {
    case "${1}" in
        *[0-9]K | *[0-9]k) digits="${1%?}"; multiplier=1024 ;;
        *[0-9]M | *[0-9]m) digits="${1%?}"; multiplier="${BYTES_PER_MEGABYTE}" ;;
        *[0-9]G | *[0-9]g) digits="${1%?}"; multiplier=1073741824 ;;
        *[0-9])            digits="${1}";   multiplier=1 ;;
        *)                 digits='';       multiplier=0 ;;
    esac

    case "${digits}" in
        '' | *[!0-9]*) echo '' ;;
        *) echo "$(( digits * multiplier ))" ;;
    esac
    return 0
}

# The container's memory limit, in bytes, or the cgroup v2 "max" sentinel. Both cgroup filesystems are
# checked because the host decides which is mounted, and a container started under cgroup v1 exposes
# only the second; an unreadable pair leaves this empty, which counts as "no limit" below.
limit=''
if [ -r /sys/fs/cgroup/memory.max ]; then
    limit="$(/bin/busybox cat /sys/fs/cgroup/memory.max)"
elif [ -r /sys/fs/cgroup/memory/memory.limit_in_bytes ]; then
    limit="$(/bin/busybox cat /sys/fs/cgroup/memory/memory.limit_in_bytes)"
fi

# Four things mean "no limit": an empty value (unreadable cgroup files), the cgroup v2 "max" sentinel,
# any other non-numeric value, and a number above UNLIMITED_ABOVE. The non-numeric arm is what makes
# this fail SAFE - anything unrecognised takes the conservative cap rather than sizing the heap against
# a host whose memory this container may not be entitled to. It is also why the numeric comparison is
# reached ONLY once the value is known to be all digits: `[ max -le ... ]` is an error, not a false,
# and an unguarded test would send exactly the values that most need the cap down the other branch.
unlimited='yes'
case "${limit}" in
    '' | *[!0-9]*) ;;
    *)
        if [ "${limit}" -le "${UNLIMITED_ABOVE}" ]; then
            unlimited='no'
        fi
        ;;
esac

# MAX_MEMORY_SIZE is the deployer-facing knob, and it is a SIZE rather than a JVM flag: one figure, in the
# same form as MAX_ATTACHMENT_SIZE and MAX_UPLOAD_SIZE, from which both the heap and the off-heap buffer
# budget below are derived. A deployment that raises what it accepts - a note attachment far above the 25M
# default, say - states the memory that needs in the same vocabulary, rather than hand-writing -Xmx and
# -XX:MaxDirectMemorySize into JDK_JAVA_OPTIONS and having to know that both exist.
#
# It is CLAMPED to the container's memory limit and never overrides it. Exceeding that limit is a KERNEL
# kill - an opaque exit 137, with no OutOfMemoryError for ExitOnOutOfMemoryError to turn into a clean
# restart - so a figure above it would be the one setting here able to make the container die silently.
budget_bytes=''
budget_from_env='no'
if [ -n "${MAX_MEMORY_SIZE:-}" ]; then
    budget_bytes="$(size_in_bytes "${MAX_MEMORY_SIZE}")"
    if [ -z "${budget_bytes}" ] || [ "${budget_bytes}" -lt "${MIN_BUDGET_BYTES}" ]; then
        echo "WARN  [diurnal] MAX_MEMORY_SIZE='${MAX_MEMORY_SIZE}' is not a usable size (expected 512M, 4G or similar, and at least 256M)" \
            "- ignoring it and sizing from the container memory limit instead"
        budget_bytes=''
    elif [ "${unlimited}" = 'no' ] && [ "${budget_bytes}" -gt "${limit}" ]; then
        echo "WARN  [diurnal] MAX_MEMORY_SIZE=${MAX_MEMORY_SIZE} is above the container memory limit - using the limit instead." \
            "Raise deploy.resources.limits.memory (and memswap_limit) in docker-compose.yml to go higher"
        budget_bytes=''
    else
        budget_from_env='yes'
    fi
fi
if [ -z "${budget_bytes}" ]; then
    if [ "${unlimited}" = 'no' ]; then
        budget_bytes="${limit}"
    else
        budget_bytes="${FALLBACK_BUDGET_BYTES}"
    fi
fi

# The remaining flags are fixed, and each is here rather than in the jlink --add-options baked into the
# JRE because they are properties of how this app is DEPLOYED, not of the runtime image.
#
# UseG1GC is pinned rather than left to ergonomics, which is the trap the sizing above creates: the JVM
# only selects G1 (and a 25% heap) when it considers itself "server class", i.e. >= ~1792 MB and
# >= 2 CPUs. ADDING a memory limit can therefore silently downgrade a deployment to SerialGC with a
# 256 MB heap, which against Argon2id's allocation bursts would be pathological. Pinning it makes the
# collector independent of how small that memory limit is.
#
# Bounding the MAXIMUM heap is what prevents the runaway a JFR recording caught (an 8 MB initial heap reaching
# 2.8 GB committed in ~13 minutes, because an unbounded maximum let G1 grow eden to 1.7 GB). A small initial
# heap is safe alongside that bound. AlwaysPreTouch is deliberately NOT set: it would turn every heap expansion
# into latency and make the whole committed heap resident.
#
# MaxDirectMemorySize bounds the OFF-heap NIO/Netty buffers, which otherwise default to the maximum heap
# size - a second budget as large as the heap itself, outside it. Left at that default the JVM's ceilings
# (heap + direct + metaspace + code cache + stacks) sum to well over the container's memory limit, and
# exceeding the limit is a KERNEL kill: an opaque exit 137, with no OutOfMemoryError for
# ExitOnOutOfMemoryError below to turn into a clean restart. Bounding it keeps that failure inside the JVM
# where it is diagnosable.
#
# It is a SHARE OF THE BUDGET (a DIRECT_MEMORY_DIVISOR-th of it, floored at DIRECT_MEMORY_MIN_MB) rather
# than a pinned figure, because body buffering is what consumes direct memory: a deployment accepting note
# attachments far above the 25M default has to be able to move this, and it moves for the same reason and
# by the same amount as the heap does. At the default 2 GiB budget the share IS the 256m this shipped with
# before it was derived, so an ordinary deployment sees no change.
#
# That 256m was not arbitrary, and the floor keeps it. A JFR recording of a real deployment - taken with
# the data import/export exercised, which is the only path that moves real volume through these buffers -
# peaked at 15.0 MB across 244 buffers, so it is ~17x the measured high-water mark, and it comfortably
# covers the default quarkus.http.limits.max-body-size (MAX_UPLOAD_SIZE, 128M).
#
# ExitOnOutOfMemoryError pairs with `restart: unless-stopped`: a JVM that has exhausted the heap should
# die and be restarted, not linger serving errors. HeapDumpOnOutOfMemoryError is deliberately ABSENT -
# a heap dump would write every decrypted note and unwrapped data key to disk in the clear, which is
# exactly the exposure the at-rest encryption exists to prevent (see NOTES.md).
#
# Built as positional parameters so every argument stays quoted; the cap is one argument or none, and
# an unquoted variable would otherwise pass java an empty string when a limit IS set.
# A heap size given in JDK_JAVA_OPTIONS WINS over this script's own sizing. The java launcher PREPENDS
# that variable to the command line, so a flag set below would silently override the operator's - which
# is exactly what happened to the perf tier: its -Xms256m was once replaced by the 512m set here, with
# nothing said, and the container ran with double the initial heap the compose file asked for.
#
# Detected PER FLAG rather than wholesale, so supplying only an initial size still leaves the MAXIMUM
# capped. An unbounded maximum is the runaway this script exists to prevent (see above), and it must not
# be possible to lose that cap by setting an unrelated heap flag.
heap_min_set='no'
heap_max_set='no'
case "${JDK_JAVA_OPTIONS:-}" in
    *-Xms*|*InitialRAMPercentage*) heap_min_set='yes' ;;
    *) heap_min_set='no' ;;
esac
case "${JDK_JAVA_OPTIONS:-}" in
    *-Xmx*|*MaxRAMPercentage*|*-XX:MaxRAM=*) heap_max_set='yes' ;;
    *) heap_max_set='no' ;;
esac
idle_gc_set='no'
case "${JDK_JAVA_OPTIONS:-}" in
    *G1PeriodicGCInterval*) idle_gc_set='yes' ;;
    *) idle_gc_set='no' ;;
esac
# One flag for the pair: a minimum above the other's maximum is refused by the JVM, so supplying either one
# hands both over.
free_ratio_set='no'
case "${JDK_JAVA_OPTIONS:-}" in
    *HeapFreeRatio*) free_ratio_set='yes' ;;
    *) free_ratio_set='no' ;;
esac
direct_memory_set='no'
case "${JDK_JAVA_OPTIONS:-}" in
    *MaxDirectMemorySize*) direct_memory_set='yes' ;;
    *) direct_memory_set='no' ;;
esac

set -- -XX:+UseG1GC
if [ "${heap_min_set}" = 'no' ]; then
    set -- "$@" "-Xms${HEAP_MIN}"
fi
if [ "${idle_gc_set}" = 'no' ]; then
    set -- "$@" "-XX:G1PeriodicGCInterval=${IDLE_GC_INTERVAL_MS}"
fi
if [ "${free_ratio_set}" = 'no' ]; then
    set -- "$@" "-XX:MinHeapFreeRatio=${MIN_HEAP_FREE_PERCENT}" "-XX:MaxHeapFreeRatio=${MAX_HEAP_FREE_PERCENT}"
fi
if [ "${budget_from_env}" = 'yes' ]; then
    # An absolute size rather than a percentage, because a percentage resolves against the container's
    # limit (or, unlimited, the host's memory) - which is the very figure MAX_MEMORY_SIZE is replacing.
    heap_mb="$(( budget_bytes * HEAP_PERCENT / 100 / BYTES_PER_MEGABYTE ))"
    if [ "${heap_max_set}" = 'no' ]; then
        set -- "$@" "-Xmx${heap_mb}m"
    fi
    echo "INFO  [diurnal] MAX_MEMORY_SIZE=${MAX_MEMORY_SIZE} - sizing the JVM from it rather than from the container memory limit"
elif [ "${unlimited}" = 'yes' ]; then
    if [ "${heap_max_set}" = 'no' ]; then
        set -- "$@" "-Xmx${FALLBACK_HEAP_MAX}"
        # Said out loud because an under-provisioned heap is otherwise invisible until the app is slow.
        echo "INFO  [diurnal] no container memory limit detected - capping the JVM heap at ${FALLBACK_HEAP_MAX}." \
            "Set one (deploy.resources.limits.memory in docker-compose.yml) to size the heap from it; see Performance Tuning in README.md"
    fi
else
    if [ "${heap_max_set}" = 'no' ]; then
        set -- "$@" "-XX:MaxRAMPercentage=${HEAP_PERCENT}"
    fi
fi

# Said out loud for the same reason as the cap above: a heap sized somewhere other than here is worth
# seeing in the log, because the reasoning in this file no longer fully describes the run. Worded for
# either flag, since the detection is per flag - supplying only a maximum still leaves the initial size
# to the branch above.
if [ "${heap_min_set}" = 'yes' ] || [ "${heap_max_set}" = 'yes' ]; then
    echo "INFO  [diurnal] heap size supplied via JDK_JAVA_OPTIONS - this entrypoint is not overriding it"
fi
if [ "${direct_memory_set}" = 'yes' ]; then
    echo "INFO  [diurnal] direct memory size supplied via JDK_JAVA_OPTIONS - this entrypoint is not overriding it"
fi

# Metaspace is NOT detected the same way, and deliberately so: it holds loaded classes, whose number is a
# property of the application rather than of the deployment, so there is no request size or memory limit a
# deployment could size it against.
set -- "$@" -XX:MaxMetaspaceSize=256m -XX:+ExitOnOutOfMemoryError
if [ "${direct_memory_set}" = 'no' ]; then
    direct_mb="$(( budget_bytes / DIRECT_MEMORY_DIVISOR / BYTES_PER_MEGABYTE ))"
    if [ "${direct_mb}" -lt "${DIRECT_MEMORY_MIN_MB}" ]; then
        direct_mb="${DIRECT_MEMORY_MIN_MB}"
    fi
    set -- "$@" "-XX:MaxDirectMemorySize=${direct_mb}m"
fi

# `exec` replaces this shell with the JVM, so java becomes PID 1 and receives SIGTERM from `docker stop`
# directly. Without it the shell would hold PID 1 and the JVM would never be signalled, leaving every
# shutdown to the kill timeout.
exec /opt/jdk/bin/java "$@" -jar quarkus-run.jar
