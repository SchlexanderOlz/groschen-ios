package org.groschen.spar.notifications

import org.groschen.spar.promotions.PromotionArchiveState

/** Android reminds through the periodic [PromotionExpiryWorker]; nothing to schedule per refresh. */
object AndroidExpiryReminderScheduler : ExpiryReminderScheduler {
    override suspend fun reschedule(state: PromotionArchiveState) = Unit
}
