package com.lucidwatch

import android.content.Context
import androidx.health.services.client.HealthServices
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.PassiveListenerConfig
import androidx.health.services.client.data.UserActivityInfo
import androidx.health.services.client.data.UserActivityState
import kotlinx.coroutines.guava.await
import java.util.Calendar

class SleepStateService : PassiveListenerService() {

    override fun onUserActivityInfoReceived(info: UserActivityInfo) {
        val isAsleep = info.userActivityState == UserActivityState.USER_ACTIVITY_ASLEEP
        RealityCheckScheduler.setUserAsleep(this, isAsleep)

        if (isAsleep) {
            val sleepStartMillis = info.stateChangeTime.toEpochMilli()
            val cal = Calendar.getInstance().apply { timeInMillis = sleepStartMillis }
            val hour = cal.get(Calendar.HOUR_OF_DAY)

            val isNightSleep = hour >= 20 || hour < 5
            if (isNightSleep && RealityCheckScheduler.isAutoRemEnabled(this)) {
                RealityCheckScheduler.scheduleNightCuesFrom(this, sleepStartMillis)
            }
        } else {
            RealityCheckScheduler.cancelNightCues(this)
        }
    }

    companion object {
        suspend fun registerPassiveSleepListener(context: Context) {
            val client = HealthServices.getClient(context).passiveMonitoringClient
            val capabilities = client.getCapabilitiesAsync().await()

            if (capabilities.supportedUserActivityStates.contains(UserActivityState.USER_ACTIVITY_ASLEEP)) {
                val config = PassiveListenerConfig.builder()
                    .setShouldUserActivityInfoBeRequested(true)
                    .build()
                client.setPassiveListenerServiceAsync(SleepStateService::class.java, config).await()
            }
        }

        suspend fun unregisterPassiveSleepListener(context: Context) {
            val client = HealthServices.getClient(context).passiveMonitoringClient
            client.clearPassiveListenerServiceAsync().await()
        }
    }
}
