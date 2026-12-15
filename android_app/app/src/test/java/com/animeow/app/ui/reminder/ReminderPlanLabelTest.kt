package com.animeow.app.ui.reminder

import org.junit.Test

class ReminderPlanLabelTest {
    @Test fun configuredDoesNotImplyDelivery() {
        check(reminderPlanLabel(true, false, true, 10, 1).contains("暂停"))
        check(reminderPlanLabel(false, true, true, 10, 1).contains("停止"))
        check(reminderPlanLabel(false, false, false, 10, 1).contains("通知关闭"))
        check(reminderPlanLabel(false, false, true, null, 1).contains("尚无"))
        check(reminderPlanLabel(false, false, true, 10, 11).contains("等待"))
        check(reminderPlanLabel(false, false, true, 10, 1).contains("下次计划"))
    }
}
