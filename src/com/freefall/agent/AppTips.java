package com.freefall.agent;

/** Built-in know-how for popular apps, added to the prompt when that app is in front. */
public class AppTips {
    public static String forPackage(String pkg) {
        if (pkg == null) return "";
        switch (pkg) {
            case "com.taobao.taobao":
            case "com.tmall.wireless":
                return "- 首页搜索框里显示的词（例如「nike男鞋」）只是淘宝推荐的提示词，不是你输入的内容。搜索时点搜索框进入搜索页，再 type 关键词并 enter:true。\n"
                     + "- 搜索：点顶部搜索框 → type 关键词并 enter:true。价格要求可以在搜索结果页点「筛选」填价格区间，比逐个看更快。\n"
                     + "- 加入购物车的完整流程：商品详情页底部点「加入购物车」→ 弹出规格面板 → 面板里的每一行规格（颜色分类、尺码/鞋码、套餐等）都必须各点选一个，选中后会高亮 → 最后点面板最底部的「确定」或「加入购物车」按钮 → 出现「添加成功」提示才算完成。\n"
                     + "- 规格面板里如果还有一行没选，底部按钮点了会没反应或提示「请选择…」，这时先检查哪一行没选，不要反复点按钮。\n"
                     + "- 规格面板底部的按钮有时不在元素列表里：看截图，用坐标点它（按钮通常在屏幕最下方，横跨整个宽度）。\n"
                     + "- 点规格面板底部按钮后，如果面板自动关闭、并且没有出现「请选择…」提示，通常就是加购成功了（成功提示很短，可能截不到）。\n"
                     + "- 购物车按店铺分组排列，最上面的不一定是刚加的。去购物车核实时，必须按商品名称、货号、规格逐一对上刚才加购的那件；对不上就如实说明，不要把别的商品当成结果。\n"
                     + "- 淘宝打开后经常停在上一次浏览的页面。如果任务要求搜索某样东西，就重新搜索，不要直接用之前停留的商品页。";
            case "com.tencent.mm":
                return "- 聊天输入框通常不在元素列表里：点屏幕最底部的输入区域让键盘弹出，然后直接用 type（不带 element）。\n"
                     + "- 如果底部显示「按住 说话」，说明在语音模式，先点左边的键盘图标切到文字模式。\n"
                     + "- 输入文字后，右下角会出现「发送」按钮，点它发送。\n"
                     + "- 找联系人：在微信首页点右上角放大镜搜索名字，比在列表里滚动查找更快。";
            case "com.tencent.mobileqq":
                return "- 聊天输入框可能不在元素列表里：点底部输入区域让键盘弹出，然后直接用 type（不带 element），再点「发送」。";
            case "tv.danmaku.bili":
                return "- 搜索：点首页顶部的搜索框，type 关键词并 enter:true。";
            case "com.android.settings":
            case "com.miui.securitycenter":
                return "- 小米/红米的亮度在：设置 → 显示与亮度（或「显示」），亮度滑块可以用 set_value；也可以从屏幕右上角下拉控制中心调节。";
            default:
                return "";
        }
    }
}
