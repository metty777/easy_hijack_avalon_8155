package com.autoai.appstore.home.ui;

/**
 * 语音助手「打开应用商店」的固定显式入口。
 *
 * HuaweiHiVoiceCar.apk 内置 assets/default_app_info_list.json 固定写死：
 *   {appName: 应用商店, packageName: com.autoai.appstore,
 *    className: com.autoai.appstore.home.ui.MainActivity, openAppMode: CLASS_NAME}
 * AppCommandGroup.openDefaultApp 按这个**显式组件名**启动 —— 包里没有这个类，
 * 语音「打开应用商店」就是没反应（不报错、不弹任何东西）。
 *
 * 所以本包必须有**两个** Activity 类：
 *   ① cn.metty.avalon.MainActivity              —— 桌面图标 + 正常入口
 *   ② com.autoai.appstore.home.ui.MainActivity  —— 语音显式组件名入口（空壳，继承 ①）
 */
public class MainActivity extends cn.metty.avalon.MainActivity {
}
