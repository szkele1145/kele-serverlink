// SPDX-License-Identifier: GPL-3.0-only
// Adapted from PF-GUGUBot v2.2.4 by ServerLink contributors, 2026-12-05.
// See LICENSE for authors, upstream files and changes.
package com.kele.serverlink.util;

import com.kele.serverlink.util.Lang;

import java.util.Map;

/**
 * QQ 表情码 → 中文描述（原版 {@code qq_emoji_map.py} 的等价实现）。
 *
 * <p>QQ 表情是**图片**（CQ face 段只带数字 id），游戏聊天框显示不了；
 * 转成文字描述（如 {@code [得意]}）才能让游戏内玩家看懂发了什么表情。
 * 表由原版数据自动生成，id → 描述保持一一对应。
 */
public final class QQEmoji {

    private static final Map<String, String> FACES = Map.ofEntries(
            Map.entry("4", Lang.t("k.2ed41c301c")),
            Map.entry("5", Lang.t("k.2d666b42a0")),
            Map.entry("8", Lang.t("k.73349f96fb")),
            Map.entry("9", Lang.t("k.b906c50cf8")),
            Map.entry("10", Lang.t("k.4d542d990c")),
            Map.entry("12", Lang.t("k.1a9f4907a0")),
            Map.entry("14", Lang.t("k.173be5d138")),
            Map.entry("16", Lang.t("k.64441b1c68")),
            Map.entry("21", Lang.t("k.443205ef55")),
            Map.entry("23", Lang.t("k.983bbdd14b")),
            Map.entry("24", Lang.t("k.5dfe03e025")),
            Map.entry("25", Lang.t("k.b946b420db")),
            Map.entry("26", Lang.t("k.d7fcef6219")),
            Map.entry("27", Lang.t("k.cdcf548109")),
            Map.entry("28", Lang.t("k.516cb7461b")),
            Map.entry("29", Lang.t("k.47533623d8")),
            Map.entry("30", Lang.t("k.d42ca0abb4")),
            Map.entry("32", Lang.t("k.10e0ce1da2")),
            Map.entry("33", Lang.t("k.5244c9afc2")),
            Map.entry("34", Lang.t("k.9d3c59ff22")),
            Map.entry("38", Lang.t("k.2658a1f355")),
            Map.entry("39", Lang.t("k.2752ad6a22")),
            Map.entry("41", Lang.t("k.0a2ad6adf2")),
            Map.entry("42", Lang.t("k.11c1df1711")),
            Map.entry("43", Lang.t("k.10c828a574")),
            Map.entry("49", Lang.t("k.9ba5a59bba")),
            Map.entry("53", Lang.t("k.a0ab33adb2")),
            Map.entry("60", Lang.t("k.d16e778992")),
            Map.entry("63", Lang.t("k.1ef2b0607d")),
            Map.entry("66", Lang.t("k.8c2d4efc75")),
            Map.entry("74", Lang.t("k.5564429f05")),
            Map.entry("75", Lang.t("k.7395cbfc40")),
            Map.entry("76", Lang.t("k.a637e7401b")),
            Map.entry("78", Lang.t("k.e74bb8aaa6")),
            Map.entry("79", Lang.t("k.026931c7f7")),
            Map.entry("85", Lang.t("k.befe1fdb86")),
            Map.entry("89", Lang.t("k.52288b4c66")),
            Map.entry("96", Lang.t("k.1a1373b26b")),
            Map.entry("97", Lang.t("k.98d5808f73")),
            Map.entry("98", Lang.t("k.156cfd4870")),
            Map.entry("99", Lang.t("k.a031f9d273")),
            Map.entry("100", Lang.t("k.f69f2863fb")),
            Map.entry("101", Lang.t("k.d7796066b4")),
            Map.entry("102", Lang.t("k.33df185ef7")),
            Map.entry("103", Lang.t("k.67bbbc7eb7")),
            Map.entry("104", Lang.t("k.2569f7ca62")),
            Map.entry("106", Lang.t("k.b369f0538f")),
            Map.entry("109", Lang.t("k.7167073faa")),
            Map.entry("111", Lang.t("k.8b58417abb")),
            Map.entry("116", Lang.t("k.a96bc85800")),
            Map.entry("118", Lang.t("k.d3773c58b3")),
            Map.entry("120", Lang.t("k.10196b7a0c")),
            Map.entry("122", Lang.t("k.4cfe73ccbe")),
            Map.entry("123", "NO"),
            Map.entry("124", "OK"),
            Map.entry("125", Lang.t("k.b1d92db75d")),
            Map.entry("129", Lang.t("k.15222034d3")),
            Map.entry("144", Lang.t("k.281f2e59a3")),
            Map.entry("147", Lang.t("k.bea2a78177")),
            Map.entry("171", Lang.t("k.6e3f37c4f6")),
            Map.entry("173", Lang.t("k.4690f7c128")),
            Map.entry("174", Lang.t("k.411dd6412d")),
            Map.entry("175", Lang.t("k.4f44a2e98d")),
            Map.entry("176", Lang.t("k.e087b817aa")),
            Map.entry("179", "doge"),
            Map.entry("180", Lang.t("k.eb3f47c4ab")),
            Map.entry("181", Lang.t("k.4afc27200f")),
            Map.entry("182", Lang.t("k.0ae4f2586f")),
            Map.entry("183", Lang.t("k.cfe7685cfa")),
            Map.entry("201", Lang.t("k.01f6eb7fdd")),
            Map.entry("203", Lang.t("k.df0408b153")),
            Map.entry("212", Lang.t("k.798473683e")),
            Map.entry("214", Lang.t("k.67162556d6")),
            Map.entry("219", Lang.t("k.7e5ccc4ac2")),
            Map.entry("222", Lang.t("k.94bc84634c")),
            Map.entry("227", Lang.t("k.20ddfd77a6")),
            Map.entry("232", Lang.t("k.79ac98bfcf")),
            Map.entry("240", Lang.t("k.8894237e70")),
            Map.entry("243", Lang.t("k.9ef77923da")),
            Map.entry("246", Lang.t("k.8d93fc520a")),
            Map.entry("262", Lang.t("k.6880424c4d")),
            Map.entry("264", Lang.t("k.3742291438")),
            Map.entry("265", Lang.t("k.377858bf09")),
            Map.entry("266", Lang.t("k.e8d01d2a05")),
            Map.entry("267", Lang.t("k.32300689f0")),
            Map.entry("268", Lang.t("k.7e10b0356a")),
            Map.entry("269", Lang.t("k.6e39073e68")),
            Map.entry("270", "emm"),
            Map.entry("271", Lang.t("k.5aab479bfd")),
            Map.entry("272", Lang.t("k.8b586c9d7b")),
            Map.entry("273", Lang.t("k.fcd0614f92")),
            Map.entry("277", Lang.t("k.434ef17cd6")),
            Map.entry("278", Lang.t("k.e15a6f3ccf")),
            Map.entry("281", Lang.t("k.c7e6181632")),
            Map.entry("282", Lang.t("k.7104168db3")),
            Map.entry("284", Lang.t("k.3f7915fd86")),
            Map.entry("285", Lang.t("k.1c92b095fd")),
            Map.entry("287", Lang.t("k.3832ede94e")),
            Map.entry("289", Lang.t("k.a2aa8a81c7")),
            Map.entry("290", Lang.t("k.9a107f01a6")),
            Map.entry("293", Lang.t("k.81c588656d")),
            Map.entry("294", Lang.t("k.3dcf6e2e64")),
            Map.entry("297", Lang.t("k.6b8793219f")),
            Map.entry("298", Lang.t("k.e6494f1bf5")),
            Map.entry("299", Lang.t("k.41ba75d602")),
            Map.entry("305", Lang.t("k.a2946ebbfd")),
            Map.entry("306", Lang.t("k.af3596610d")),
            Map.entry("307", Lang.t("k.2383df573f")),
            Map.entry("314", Lang.t("k.63d0ddf0fc")),
            Map.entry("315", Lang.t("k.2e92248c4b")),
            Map.entry("317", Lang.t("k.20705a2a99")),
            Map.entry("318", Lang.t("k.9f6f41848a")),
            Map.entry("319", Lang.t("k.ddfabf3f96")),
            Map.entry("320", Lang.t("k.3f1d1be560")),
            Map.entry("322", Lang.t("k.8905c1ae4d")),
            Map.entry("324", Lang.t("k.cca5cb335e")),
            Map.entry("326", Lang.t("k.07393f24e1")),
            Map.entry("9728", Lang.t("k.ff2e334602")),
            Map.entry("9749", Lang.t("k.bacf0d4dc7")),
            Map.entry("9786", Lang.t("k.a6b7bbc943")),
            Map.entry("10024", Lang.t("k.192d0c6048")),
            Map.entry("10060", Lang.t("k.197da840fb")),
            Map.entry("10068", Lang.t("k.bc6bcf4048")),
            Map.entry("127801", Lang.t("k.222a17e65a")),
            Map.entry("127817", Lang.t("k.8124e46d6e")),
            Map.entry("127822", Lang.t("k.79b2e258b3")),
            Map.entry("127827", Lang.t("k.f031439c5a")),
            Map.entry("127836", Lang.t("k.de2b049069")),
            Map.entry("127838", Lang.t("k.bee59fae6e")),
            Map.entry("127847", Lang.t("k.b9059d8b51")),
            Map.entry("127866", Lang.t("k.f35ad462c8")),
            Map.entry("127867", Lang.t("k.ce1dc41718")),
            Map.entry("127881", Lang.t("k.14689718ca")),
            Map.entry("128027", Lang.t("k.ea119849df")),
            Map.entry("128046", Lang.t("k.371ed11446")),
            Map.entry("128051", Lang.t("k.de8ed528f1")),
            Map.entry("128053", Lang.t("k.95f1815b52")),
            Map.entry("128074", Lang.t("k.f5ae6b9523")),
            Map.entry("128076", Lang.t("k.a59fd77e8b")),
            Map.entry("128077", Lang.t("k.c71074f10a")),
            Map.entry("128079", Lang.t("k.9867a7653c")),
            Map.entry("128089", Lang.t("k.8df9dcc279")),
            Map.entry("128102", Lang.t("k.48a095ce8b")),
            Map.entry("128104", Lang.t("k.ae263b80e7")),
            Map.entry("128147", Lang.t("k.9e56154ff9")),
            Map.entry("128157", Lang.t("k.5c610d78fe")),
            Map.entry("128164", Lang.t("k.328b2ea0e6")),
            Map.entry("128166", Lang.t("k.093017958a")),
            Map.entry("128168", Lang.t("k.dbd3769c78")),
            Map.entry("128170", Lang.t("k.71d15f97c6")),
            Map.entry("128235", Lang.t("k.c48639fe10")),
            Map.entry("128293", Lang.t("k.b4836bdb60")),
            Map.entry("128513", Lang.t("k.2fadbf172e")),
            Map.entry("128514", Lang.t("k.ec1f4d9eac")),
            Map.entry("128516", Lang.t("k.41407f7fc4")),
            Map.entry("128522", Lang.t("k.bc2df9719a")),
            Map.entry("128524", Lang.t("k.662cd5772b")),
            Map.entry("128527", Lang.t("k.48fb1750b3")),
            Map.entry("128530", Lang.t("k.1b8bcd058f")),
            Map.entry("128531", Lang.t("k.c6b9c083ab")),
            Map.entry("128532", Lang.t("k.30cba6316b")),
            Map.entry("128536", Lang.t("k.0d7147cf0e")),
            Map.entry("128538", Lang.t("k.cf139d9c4c")),
            Map.entry("128540", Lang.t("k.9b7d8436ad")),
            Map.entry("128541", Lang.t("k.0fee4ca03a")),
            Map.entry("128557", Lang.t("k.28866bf50b")),
            Map.entry("128560", Lang.t("k.459ff0ca24")),
            Map.entry("128563", Lang.t("k.cc1d51161f"))
    );

    private QQEmoji() {
    }

    /**
     * 表情码 → {@code [描述]}；未知码返回 {@code null}（调用方决定如何降级）。
     */
    public static String describe(String faceId) {
        if (faceId == null || faceId.isEmpty()) {
            return null;
        }
        String desc = FACES.get(faceId.trim());
        return desc == null ? null : "[" + desc + "]";
    }

    /** 已知表情数量。 */
    public static int size() {
        return FACES.size();
    }
}
