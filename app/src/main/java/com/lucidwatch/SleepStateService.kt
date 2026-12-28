package com.lucidwatch

import android.content.Context
import androidx.health.services.client.HealthServices
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.PassiveListenerConfig
import androidx.health.services.client.data.UserActivityInfo
import androidx.health.services.client.data.UserActivityState
import java.util.Calendar
import kotlinx.coroutines.guava.await

class SleepStateService : PassiveListenerService() {

    override fun onUserActivityInfoReceived(info: UserActivityInfo) {
        if (info.userActivityState == UserActivityState.USER_ACTIVITY_UNKNOWN) return

        val stateName =
                when (info.userActivityState) {
                    UserActivityState.USER_ACTIVITY_ASLEEP -> "ASLEEP"
                    UserActivityState.USER_ACTIVITY_PASSIVE -> "PASSIVE"
                    UserActivityState.USER_ACTIVITY_EXERCISE -> "EXERCISE"
                    else -> "UNKNOWN"
                }

        val isAsleep = info.userActivityState == UserActivityState.USER_ACTIVITY_ASLEEP
        val stateChangeMillis = info.stateChangeTime.toEpochMilli()

        // Log state transition into passive_sleep_log.csv
        LucidLogger.logEvent(
                context = this,
                sleepState = stateName,
                metric = "STATE_CHANGE",
                value = "0",
                timestamp = info.stateChangeTime
        )

        RealityCheckScheduler.setUserAsleep(this, isAsleep, stateChangeMillis)

        if (isAsleep) {
            val cal = Calendar.getInstance().apply { timeInMillis = stateChangeMillis }
            val hour = cal.get(Calendar.HOUR_OF_DAY)

            val isNightSleep = hour >= 20 || hour < 8
            if (isNightSleep && RealityCheckScheduler.isAutoRemEnabled(this)) {
                LucidLogger.logEvent(
                        context = this,
                        sleepState = "ASLEEP",
                        metric = "NIGHT_SESSION_START",
                        value = "1",
                        timestamp = info.stateChangeTime
                )
                RealityCheckScheduler.startNewNightSession(this, stateChangeMillis)
                RealityCheckScheduler.scheduleNextBiometricSample(this, delayMs = 30_000L)
            }
        } else {
            RealityCheckScheduler.cancelBiometricSampling(this)
            RealityCheckScheduler.cancelNightCues(this)
        }
    }

    companion object {
        suspend fun registerPassiveSleepListener(context: Context) {
            val client = HealthServices.getClient(context).passiveMonitoringClient
            val capabilities = client.getCapabilitiesAsync().await()

            if (capabilities.supportedUserActivityStates.contains(
                            UserActivityState.USER_ACTIVITY_ASLEEP
                    )
            ) {
                val config =
                        PassiveListenerConfig.builder()
                                .setShouldUserActivityInfoBeRequested(true)
                                .build()
                client.setPassiveListenerServiceAsync(SleepStateService::class.java, config).await()
                LucidLogger.logEvent(context, "UNKNOWN", "REGISTERED", "1")
            }
        }

        suspend fun unregisterPassiveSleepListener(context: Context) {
            val client = HealthServices.getClient(context).passiveMonitoringClient
            client.clearPassiveListenerServiceAsync().await()
            LucidLogger.logEvent(context, "UNKNOWN", "UNREGISTERED", "0")
        }
    }
}
