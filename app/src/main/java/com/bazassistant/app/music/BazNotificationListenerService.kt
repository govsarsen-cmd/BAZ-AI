package com.bazassistant.app.music

import android.service.notification.NotificationListenerService

/** Required by MediaSessionManager.getActiveSessions; enabled explicitly by the user. */
class BazNotificationListenerService : NotificationListenerService()
