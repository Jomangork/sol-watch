package local.solwatch.app.watch

/** 0.5.1d5: which research flask to draw. Level shows a solar flare (half = income cut), bubbles show a running job, a cork shows an idle lab saving points. */
enum class FlaskState { RUNNING, IDLE, FLARE_RUNNING, FLARE_IDLE }

object Flask {
    /** [flare] = a flare is cutting the income now; [anyJob] = at least one research slot has a job. Idle means both slots are empty. */
    fun pick(flare: Boolean, anyJob: Boolean): FlaskState = when {
        flare && anyJob -> FlaskState.FLARE_RUNNING
        flare -> FlaskState.FLARE_IDLE
        anyJob -> FlaskState.RUNNING
        else -> FlaskState.IDLE
    }
}
