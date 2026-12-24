# Memory footprint

**The app held ~1.2 GB while only ~75 MB of heap was live.** `scripts/start.sh` started the heap at its maximum
(65% of the container limit), so G1 filled all of it before collecting and never returned any. It was not a leak.

Measured on the production image, 2g limit, 2 CPUs, `seed.mjs` then `load.mjs` at `PERF_RATE=5` for 25s, JVM RSS in MB:

| Heap flags                                     | after load | idle | Login p95 |
|------------------------------------------------|------------|------|-----------|
| Initial = maximum (the former default)         | 1202       | 1201 | 166 ms    |
| `-Xms64m`                                      | 834        | 833  | 239 ms    |
| `-Xms64m` + periodic GC, default free ratios   | 785        | 784  | 204 ms    |
| `-Xms64m` + periodic GC, free ratios 30/50     | 811        | 443  | 106 ms    |
| `-Xms64m` + periodic GC, free ratios 10/30     | 826        | 406  | 98 ms     |
| Former default at a 1g limit                   | 777        | 775  | 329 ms    |

- **The free ratios are load-bearing.** A periodic collection alone returned nothing; G1 kept the space as spare heap.
- **Read the latency column as "no visible cost", not as a ranking.** The rows come from two batches of concurrent
  stacks, and the 10/30 variant measured 1.71s in the other batch. 30/50 was chosen as the gentler of the two.
- The runs used an 8s interval to keep them short; 60s ships. G1 checks once per interval, so memory comes
  back up to TWO intervals after the last collection - an idle wait of 80s showed no change at all. Verified with the shipped script: 870 -> 492 MB
  at the 120s mark, for a 20 ms pause.
- **The maximum is deliberately unchanged**: concurrent imports need ~512 MB of heap (see `TRANSFER.md`).
- **A CPU limit costs boot time**: 4-5s to readiness at 2 CPUs, 18s at 0.5, against a 30s `HEALTHCHECK` start period.
