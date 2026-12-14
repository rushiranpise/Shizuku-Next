package moe.shizuku.manager.start

/**
 * Whether a failed start should be retried, or whether it should stop and say why.
 *
 * A start that forces wireless debugging asks the framework to leave the daemon on without a
 * network, which it will not: with no Wi-Fi every write the attempt makes is taken back within
 * about a tenth of a second, so the attempt spends its full window asking and then finds no port.
 * That is worth a few tries - a refusal on the first pass is not a promise about the second, and
 * the phone may well join a network while an attempt is running - but not the hours WorkManager
 * would spend on it. Nothing in the app can change the answer, so past a couple of tries the retry
 * only asks the framework the same question again, a couple of minutes of writes at a time. That
 * was issue #302: a two-minute burst, a backoff, and the same burst again, indefinitely.
 *
 * Deliberately just the arithmetic, so the rule can be tested without WorkManager or a device.
 */
internal object StartRetryRule {

    /**
     * How many attempts a forced start gets before it gives up.
     *
     * Three: the first is the one the request was for, and the two after it cover the transient
     * refusals that are the point of retrying at all. Whether it works is decided by the framework
     * and the network, neither of which changes in the next couple of minutes without somebody
     * doing something - and when somebody does something, they can press Start.
     */
    const val FORCED_ATTEMPTS = 3

    /**
     * Whether a failed start should be retried after it made [attemptsMade] attempts.
     *
     * An unforced start is unchanged: its worker carries a Wi-Fi constraint, so a retry is a wait
     * for the network as much as another attempt, and a start that cannot succeed now may well
     * succeed once the phone has one. A forced start has no such constraint - the experiment is
     * exactly the promise that no network is needed - so what is left of its retries is the heavy
     * attempt itself, and there is a limit past which it is only repeating that.
     */
    fun shouldRetry(forced: Boolean, attemptsMade: Int): Boolean =
        !forced || attemptsMade < FORCED_ATTEMPTS

    /**
     * The attempt number to report and decide on.
     *
     * Whichever count is further along wins: WorkManager increments its own on a retry, while the
     * carried count survives a retry that arrives as a new worker. Both are one-based here.
     */
    fun attemptsMade(runAttemptCount: Int, carriedAttempts: Int): Int =
        maxOf(runAttemptCount + 1, carriedAttempts + 1)
}
