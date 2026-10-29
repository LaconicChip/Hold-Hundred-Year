package com.holdhundredyear.event;

import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 事件文案槽位渲染：处理 {@code {stock}} / {@code {amount}} / {@code {user}} 三个白名单槽位。
 *
 * <p>纯函数，无状态、不碰库、不消费随机数之外的任何资源——掷点顺序即调用顺序，
 * 所以"语句搬进新类"不会改变同种子的结果。
 */
final class EventTextRenderer {

    /** 槽位解析：白名单 {stock}/{amount}/{user}。 */
    private static final Pattern SLOT_PATTERN = Pattern.compile("\\{(stock|amount|user)\\}");

    /** 股友昵称字符集：[A-Z0-9]。 */
    private static final String USER_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    private EventTextRenderer() {
    }

    /** 槽位填充：{stock}→stockName（仅 STOCK 骨架使用）、{amount}→随机金额、{user}→随机股友。 */
    static String fillSlots(String text, String stockName, Random rng) {
        Matcher matcher = SLOT_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String replacement = switch (matcher.group(1)) {
                case "stock" -> stockName;
                case "amount" -> rollAmount(rng);
                default -> rollUser(rng);
            };
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** 随机金额：0.3~80 亿均匀掷点，不足 1 亿折算为万。 */
    static String rollAmount(Random rng) {
        double v = rng.nextDouble(0.3, 80);
        return v >= 1 ? String.format("%.1f 亿", v) : String.format("%.0f 万", v * 10000);
    }

    /** 随机股友昵称："股友" + 6 位 [A-Z0-9]。 */
    static String rollUser(Random rng) {
        StringBuilder sb = new StringBuilder("股友");
        for (int i = 0; i < 6; i++) {
            sb.append(USER_CHARS.charAt(rng.nextInt(USER_CHARS.length())));
        }
        return sb.toString();
    }
}
