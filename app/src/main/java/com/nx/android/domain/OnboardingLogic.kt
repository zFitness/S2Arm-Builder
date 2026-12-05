package com.nx.android.domain

/** The guided setup's steps */
enum class ObStep { WELCOME, ENV, KEYS, UNIVERSAL, DONE }

/** What the machine can do right now: the facts the gates read */
data class ObFacts(
    val storageOk: Boolean,
    val freeGB: Long,
    val neededGB: Long,
    val envReady: Boolean,
    val keysPath: String,
    val keysOk: Boolean,
    val keysSkipped: Boolean,
    /**
     * The app is exempt from the power saving. It is a fact the screens show but no gate reads: the long
     * background work is stopped halfway without it, but some ROMs never report it as granted, and a
     * check that blocks the setup on those phones is worse than a hint.
     */
    val batteryOk: Boolean = false,
    /**
     * 通用 App 的安装态（portrait-three-page-shell S2）：UniversalAppCheck.resolve 的结果。
     * 引导的这一步**不是闸门**——装不上（玩家取消 / 失败）不困住引导，交付链会再引导一次
     * （幂等）；这一步只做「首启备齐」这件事。
     */
    val universal: UniversalAppCheck.State = UniversalAppCheck.State.NOT_INSTALLED,
)

/**
 * The onboarding's pure rules: which step may advance, and where a saved step lands when the machine changed
 * under it. Free of Android, so the tests run on the JVM.
 */
object OnboardingLogic {

    /** Restore a persisted step only for a setup the player deferred, then re-check its prerequisites. */
    fun resume(savedStep: String, deferred: Boolean, facts: ObFacts): ObStep {
        if (savedStep.isEmpty() || !deferred) return ObStep.WELCOME
        val parsed = runCatching { ObStep.valueOf(savedStep) }.getOrDefault(ObStep.WELCOME)
        return revalidate(parsed, facts)
    }

    fun canAdvance(step: ObStep, f: ObFacts): Boolean = when (step) {
        ObStep.WELCOME -> f.storageOk && f.freeGB >= f.neededGB
        ObStep.ENV -> f.envReady
        ObStep.KEYS -> f.keysOk || f.keysSkipped
        // 通用 App 步不拦人：未装可以过（安装引导给了就尽责了），装不上交付链还会再引导（幂等）
        ObStep.UNIVERSAL -> true
        ObStep.DONE -> false
    }

    /**
     * What the step's own action may do. The last step's action is the way into the library, and that is
     * always allowed; the other steps move on to the next one, so their answer is the next one's premise.
     */
    fun canAct(step: ObStep, f: ObFacts): Boolean =
        if (step == ObStep.DONE) true else canAdvance(step, f)

    /**
     * Where a saved step lands now: back to the earliest one whose premise no longer holds. The permission
     * taken away lands on Welcome, an environment that went missing on Env, keys that stopped being valid on
     * Keys; a step before all that stays. 通用 App 步没有前提（它不是闸门），不回退。
     */
    fun revalidate(saved: ObStep, f: ObFacts): ObStep {
        var s = saved
        if (!f.storageOk) return ObStep.WELCOME
        if (s.ordinal > ObStep.ENV.ordinal && !f.envReady) s = ObStep.ENV
        if (s.ordinal > ObStep.KEYS.ordinal && !(f.keysOk || f.keysSkipped)) s = ObStep.KEYS
        return s
    }
}
