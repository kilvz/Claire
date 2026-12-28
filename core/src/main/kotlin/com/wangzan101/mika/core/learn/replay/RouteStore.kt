package com.wangzan101.mika.core.learn.replay

import com.wangzan101.mika.core.miniapp.PageValues

/**Learned practices.*/
interface RouteStore {
    fun all(): List<Route>
    fun put(r: Route)
    fun remove(id: String)
    fun clear()
    fun count(): Int

    /** Read the entry with [id], rewrite it and write it back; if [change] returns null nothing is changed. Implementations used concurrently must lock the whole operation, so no other change can slip in between the read and the write. */
    fun update(id: String, change: (Route) -> Route?) {
        all().firstOrNull { it.id == id }?.let(change)?.let(::put)
    }

    /**When the same template (according to the original word ratio, the tag of the page value is not different, see [sameTemplate]) already has a route, the new route is used to replace the old one (see [replacing]). The implementation of concurrent use requires overall locking.*/
    fun putReplacing(r: Route) {
        val old = all().filter { sameTemplate(it, r) }
        put(replacing(r, old))
        old.filter { it.id != r.id }.forEach { remove(it.id) }
    }
}

/**Restore a deactivated route: Clear the error count so you can follow it again next time.*/
fun Route.restored(): Route = copy(disabled = false, consecutiveMisses = 0, missStep = null, consecutiveBlocked = 0, blockedStep = null)

/** The run record entry for "a route was just disabled" (the name of [com.wangzan101.mika.core.run.record.RunEvent.State], detail is the route's id). */
const val ROUTE_DISABLED_STATE = "route_disabled"

/**Same template: by original word ratio (small application page values ​​with a pair of invisible tags, see [PageValues]).*/
fun sameTemplate(a: Route, b: Route): Boolean = PageValues.plain(a.template) == PageValues.plain(b.template)

/**The same path: the tools, parameters, and goals of each step are the same (the anchor point is slightly different each time the screen is read, so it does not count).*/
fun samePath(a: Route, b: Route): Boolean =
    a.steps.size == b.steps.size && a.steps.zip(b.steps).all { (x, y) -> x.tool == y.tool && x.argsJson == y.argsJson && x.target == y.target }

/**
 * What does the new route bring when replacing an old route with the same template: take the maximum success count; if the path does not change, the error count and deactivated status will be used.
 *(Which step on the same path did not match before, and a new record should not be erased); changing the path is a new approach, and the error count starts from zero. If there is no new route with a name, the old one will be used.。
 */
fun replacing(r: Route, old: List<Route>): Route {
    val successes = maxOf(r.successes, old.maxOfOrNull { it.successes } ?: 0)
    //Name (the title taken when importing) If the new route is not available, the old one will be used.
    val title = r.title ?: old.firstNotNullOfOrNull { it.title }
    val same = old.firstOrNull { samePath(it, r) } ?: return r.copy(successes = successes, title = title)
    return r.copy(successes = successes, consecutiveMisses = same.consecutiveMisses, missStep = same.missStep,
        consecutiveBlocked = same.consecutiveBlocked, blockedStep = same.blockedStep, disabled = same.disabled, title = title)
}
