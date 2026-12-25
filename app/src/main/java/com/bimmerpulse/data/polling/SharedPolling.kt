package com.bimmerpulse.data.polling

import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.VehicleMetricsEvent
import com.bimmerpulse.domain.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What to ask the car: the commands, and how often ("every Nth cycle"; a command not listed uses its own default). */
data class PollSchedule(
    val commands: List<ObdCommand> = emptyList(),
    val everyNthCycle: Map<ObdCommand, Int> = emptyMap(),
    /** BMW values shown as gauges, read apart from the commands. */
    val bmwValues: Set<BmwValue> = emptySet()
)

/**
 * One poll per adapter session, shared by everything that wants values (dashboard, car screen, background
 * recording), because a session takes only one poller at a time.
 *
 * - The first collector of a session's [repository] flow starts one underlying poll; later ones join it, get the
 *   latest values at once and then the same events. It is cancelled when the last collector leaves, and the
 *   collector's cancellation completes only after the poll has finished (so the session is free again).
 * - The poll asks the union of the schedules of all collectors plus [always], ordered like `ObdCommand.DASHBOARD`
 *   (commands not in it after those). A command wanted by several is asked as often as the most frequent one wants.
 *   Schedules are read every cycle, so changes apply without restarting the poll.
 * - When the underlying poll ends with `Stopped`, every collector gets it and completes; the next collector starts
 *   a new poll.
 *
 * Not thread-safe: [scope] and all collectors must run on the same single thread (the app uses Main).
 *
 * @param scope where the underlying polls run.
 * @param pollerFor builds the real poll of a session from the command list and the every-Nth map it reads each cycle.
 * @param always asked in every shared poll, whoever collects (the recording set while recording is on).
 */
class SharedPolling(
    private val scope: CoroutineScope,
    private val pollerFor: (ObdSession, () -> List<ObdCommand>, () -> Map<ObdCommand, Int>) -> VehicleRepository,
    private val always: () -> PollSchedule = { PollSchedule() }
) {
    private class Collector(val schedule: () -> PollSchedule) {
        val events = Channel<VehicleMetricsEvent>(Channel.UNLIMITED)
    }

    private class Poll {
        val collectors = mutableListOf<Collector>()
        var latest: VehicleMetricsEvent.Update? = null
        var finished = false
        lateinit var job: Job
    }

    private val running = mutableMapOf<ObdSession, Poll>()

    /** The BMW values that the collectors of all running polls want. */
    fun wantedBmwValues(): Set<BmwValue> =
        running.values.flatMapTo(linkedSetOf()) { poll -> poll.collectors.flatMap { it.schedule().bmwValues } }

    /** The last underlying poll of each session: the next one waits until it has released the session. */
    private val lastJobs = mutableMapOf<ObdSession, Job>()

    /** A view of the shared poll of [session] that wants [schedule]. */
    fun repository(session: ObdSession, schedule: () -> PollSchedule): VehicleRepository = object : VehicleRepository {
        override fun observeMetrics(): Flow<VehicleMetricsEvent> = flow {
            val collector = Collector(schedule)
            val poll = join(session, collector)
            try {
                for (event in collector.events) emit(event)
            } finally {
                poll.collectors.remove(collector)
                val last = poll.collectors.isEmpty()
                if (last && running[session] === poll) running.remove(session)
                if (last || poll.finished) {
                    withContext(NonCancellable) {
                        if (last) poll.job.cancel()
                        poll.job.join()
                    }
                }
            }
        }
    }

    private fun join(session: ObdSession, collector: Collector): Poll {
        running[session]?.let { poll ->
            poll.latest?.let { collector.events.trySend(it) }
            poll.collectors.add(collector)
            return poll
        }
        val poll = Poll()
        poll.collectors.add(collector)
        running[session] = poll
        val previous = lastJobs[session]
        poll.job = scope.launch {
            previous?.join()
            pollerFor(session, { commandsOf(poll) }, { everyNthOf(poll) })
                .observeMetrics()
                .collect { deliver(session, poll, it) }
        }
        lastJobs[session] = poll.job
        return poll
    }

    private fun deliver(session: ObdSession, poll: Poll, event: VehicleMetricsEvent) {
        val stopped = event is VehicleMetricsEvent.Stopped
        if (event is VehicleMetricsEvent.Update) poll.latest = event
        if (stopped) {
            // Before anyone hears of it: whoever starts again from here gets a new poll.
            poll.finished = true
            if (running[session] === poll) running.remove(session)
        }
        for (collector in poll.collectors.toList()) {
            collector.events.trySend(event)
            if (stopped) collector.events.close()
        }
    }

    private fun schedulesOf(poll: Poll): List<PollSchedule> = poll.collectors.map { it.schedule() } + always()

    private fun commandsOf(poll: Poll): List<ObdCommand> {
        val wanted = schedulesOf(poll).flatMapTo(mutableSetOf()) { it.commands }
        return ObdCommand.DASHBOARD.filter { it in wanted } + (wanted - ObdCommand.DASHBOARD.toSet()).sorted()
    }

    private fun everyNthOf(poll: Poll): Map<ObdCommand, Int> {
        val result = mutableMapOf<ObdCommand, Int>()
        for (schedule in schedulesOf(poll)) {
            for (command in schedule.commands) {
                val every = schedule.everyNthCycle[command] ?: command.everyNthCycle
                result[command] = minOf(every, result[command] ?: every)
            }
        }
        return result
    }
}
