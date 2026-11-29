package com.harsh.drivedeck

import android.service.notification.NotificationListenerService

/**
 * Empty on purpose. Android only lets an app read other apps' "now playing"
 * sessions if the user enables it as a notification listener.
 */
class MediaListener : NotificationListenerService()
