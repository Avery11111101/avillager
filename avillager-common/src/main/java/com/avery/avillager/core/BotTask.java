package com.avery.avillager.core;

/**
 * 隨從任務介面（Follow / Mine / Fill / Build / Idle）。
 */
public interface BotTask {

    /** 任務啟動時呼叫 */
    void start(BotInstance bot);

    /** 每 tick 呼叫（或依排程週期呼叫） */
    void tick(BotInstance bot);

    /** 任務停止或被取代時呼叫 */
    void stop(BotInstance bot);

    /** 任務代號 */
    String getName();

    /** 顯示於 GUI 或提示詞中的中文狀態說明 */
    String getStatusText();
}
