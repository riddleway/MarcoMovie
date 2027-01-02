package com.pilipala.marcomovie;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Major Film Studios &amp; Streaming Brands showcase across Home sections (厂牌 · 各大影业专题).
 *
 * <p>Provides 2-column (3-column on wide tablets/foldables) visual studio showcase cards styled
 * with full-bleed cinema artwork, centered studio wordmark/badge emblem, dark gradient scrim,
 * Chinese title, editorial tagline, and curated work count across 5 category tabs ({@code 全部},
 * {@code 影视}, {@code 动画}, {@code 流媒体}, {@code 华语}) as well as contextual strips on each Home
 * category board ({@code 电影}, {@code 剧集}, {@code 动漫}, {@code 综艺}, {@code 华语}).
 *
 * <p>Strictly zero built-in stream URLs: tapping any studio opens {@link MobileCuratedWallScreen}
 * where selecting a title resolves exclusively against the user's configured sources, and renders
 * nothing when {@code a.privateMode} is active.
 */
final class MobileStudioBrands {
    static final int TAB_ALL = 0;
    static final int TAB_FILM = 1;
    static final int TAB_ANIMATION = 2;
    static final int TAB_STREAMING = 3;
    static final int TAB_CHINESE = 4;

    static final String[] TAB_LABELS = {"全部", "影视", "动画", "流媒体", "华语"};

    static final int EMBLEM_PLAIN_SERIF = 0;
    static final int EMBLEM_RED_BOX_SPLIT = 1;
    static final int EMBLEM_WIDE_SPACED = 2;
    static final int EMBLEM_BOLD_RED = 3;
    static final int EMBLEM_SHIELD_PILL = 4;
    static final int EMBLEM_CLEAN_SANS = 5;

    private static int activeHomeTab = TAB_ALL;

    static final class StudioBrand {
        final String id;
        final int boardTab;
        final String cnTitle;
        final String logoPrimary;
        final String logoSecondary;
        final int emblemStyle;
        final String tagline;
        final int accentColor;
        final int gradStart;
        final int gradEnd;
        final boolean featuredInAll;
        final List<Cms.Video> items;

        StudioBrand(
                String id,
                int boardTab,
                String cnTitle,
                String logoPrimary,
                String logoSecondary,
                int emblemStyle,
                String tagline,
                int accentColor,
                int gradStart,
                int gradEnd,
                boolean featuredInAll,
                List<Cms.Video> items) {
            this.id = id;
            this.boardTab = boardTab;
            this.cnTitle = cnTitle;
            this.logoPrimary = logoPrimary;
            this.logoSecondary = logoSecondary == null ? "" : logoSecondary;
            this.emblemStyle = emblemStyle;
            this.tagline = tagline;
            this.accentColor = accentColor;
            this.gradStart = gradStart;
            this.gradEnd = gradEnd;
            this.featuredInAll = featuredInAll;
            this.items = Collections.unmodifiableList(items);
        }
    }

    static final List<StudioBrand> ALL_BRANDS = buildAllBrands();

    private MobileStudioBrands() {}

    private static Cms.Video work(
            String id, String title, String year, String area, String score, String category) {
        Cms.Video v = new Cms.Video();
        v.id = id;
        v.title = title;
        v.year = year;
        v.area = area;
        v.remarks = score;
        MobileCuratedDiscovery.registerSeedCategory(id, category);
        String cachedPoster = MobileCuratedDiscovery.peekResolvedPoster(id);
        if (!cachedPoster.isEmpty()) {
            v.poster = cachedPoster;
        }
        return v;
    }

    private static List<StudioBrand> buildAllBrands() {
        List<StudioBrand> list = new ArrayList<>(20);
        // --- 1. 影视 (Hollywood & Global Cinema Majors) ---
        list.add(
                new StudioBrand(
                        "studio_marvel",
                        TAB_FILM,
                        "漫威影业",
                        "MARVEL",
                        "STUDIOS",
                        EMBLEM_RED_BOX_SPLIT,
                        "漫威漫画英雄的银幕世界",
                        0xFFE62429,
                        0xFF2B1218,
                        0xFF141824,
                        true,
                        Arrays.asList(
                                work("sb:mv:1", "复仇者联盟4：终局之战", "2019", "美国", "豆瓣 8.5", "电影"),
                                work("sb:mv:2", "复仇者联盟3：无限战争", "2018", "美国", "豆瓣 8.1", "电影"),
                                work("sb:mv:3", "银河护卫队3", "2023", "美国", "豆瓣 8.4", "电影"),
                                work("sb:mv:4", "死侍与金刚狼", "2024", "美国", "豆瓣 7.3", "电影"),
                                work("sb:mv:5", "蜘蛛侠：英雄无归", "2021", "美国", "豆瓣 7.9", "电影"),
                                work("sb:mv:6", "钢铁侠", "2008", "美国", "豆瓣 8.4", "电影"),
                                work("sb:mv:7", "美国队长2", "2014", "美国", "豆瓣 8.0", "电影"),
                                work("sb:mv:8", "雷神3：诸神黄昏", "2017", "美国", "豆瓣 7.4", "电影"),
                                work("sb:mv:9", "奇异博士", "2016", "美国", "豆瓣 7.7", "电影"),
                                work("sb:mv:10", "银河护卫队", "2014", "美国", "豆瓣 8.1", "电影"),
                                work("sb:mv:11", "洛基 第一季", "2021", "美国", "豆瓣 8.5", "电视剧"))));
        list.add(
                new StudioBrand(
                        "studio_a24",
                        TAB_FILM,
                        "A24",
                        "A24",
                        "",
                        EMBLEM_PLAIN_SERIF,
                        "独立电影与先锋叙事",
                        0xFFD4AF37,
                        0xFF23201B,
                        0xFF101216,
                        true,
                        Arrays.asList(
                                work("sb:a24:1", "瞬息全宇宙", "2022", "美国", "豆瓣 7.7", "电影"),
                                work("sb:a24:2", "过往人生", "2023", "美国", "豆瓣 7.7", "电影"),
                                work("sb:a24:3", "怒呛人生", "2023", "美国", "豆瓣 8.6", "电视剧"),
                                work("sb:a24:4", "晒后假日", "2022", "英国", "豆瓣 8.1", "电影"),
                                work("sb:a24:5", "伯德小姐", "2017", "美国", "豆瓣 8.0", "电影"),
                                work("sb:a24:6", "房间", "2015", "爱尔兰", "豆瓣 8.8", "电影"),
                                work("sb:a24:7", "机械姬", "2014", "英国", "豆瓣 7.6", "电影"),
                                work("sb:a24:8", "鲸", "2022", "美国", "豆瓣 8.0", "电影"),
                                work("sb:a24:9", "月光男孩", "2016", "美国", "豆瓣 7.4", "电影"),
                                work("sb:a24:10", "遗传厄运", "2018", "美国", "豆瓣 7.4", "电影"),
                                work("sb:a24:11", "仲夏夜惊魂", "2019", "美国", "豆瓣 6.6", "电影"))));
        list.add(
                new StudioBrand(
                        "studio_warner",
                        TAB_FILM,
                        "华纳兄弟",
                        "WARNER BROS.",
                        "WB",
                        EMBLEM_SHIELD_PILL,
                        "百年胶片与史诗巨制",
                        0xFF3B82F6,
                        0xFF10203D,
                        0xFF0B101C,
                        true,
                        Arrays.asList(
                                work("sb:wb:1", "沙丘2", "2024", "美国", "豆瓣 8.2", "电影"),
                                work("sb:wb:2", "蝙蝠侠：黑暗骑士", "2008", "美国", "豆瓣 9.2", "电影"),
                                work("sb:wb:3", "盗梦空间", "2010", "美国", "豆瓣 9.4", "电影"),
                                work("sb:wb:4", "星际穿越", "2014", "美国", "豆瓣 9.4", "电影"),
                                work("sb:wb:5", "黑客帝国", "1999", "美国", "豆瓣 9.1", "电影"),
                                work("sb:wb:6", "哈利·波特与魔法石", "2001", "英国", "豆瓣 9.2", "电影"),
                                work("sb:wb:7", "芭比", "2023", "美国", "豆瓣 8.0", "电影"),
                                work("sb:wb:8", "指环王3：无敌归来", "2003", "美国", "豆瓣 9.3", "电影"),
                                work("sb:wb:9", "疯狂的麦克斯4：狂暴之路", "2015", "澳大利亚", "豆瓣 8.7", "电影"),
                                work("sb:wb:10", "银翼杀手2049", "2017", "美国", "豆瓣 8.3", "电影"),
                                work("sb:wb:11", "小丑", "2019", "美国", "豆瓣 8.7", "电影"))));
        list.add(
                new StudioBrand(
                        "studio_universal",
                        TAB_FILM,
                        "环球影业",
                        "UNIVERSAL",
                        "",
                        EMBLEM_WIDE_SPACED,
                        "好莱坞视效与类型经典",
                        0xFF38BDF8,
                        0xFF0F2537,
                        0xFF0C121B,
                        false,
                        Arrays.asList(
                                work("sb:uni:1", "奥本海默", "2023", "美国", "豆瓣 8.8", "电影"),
                                work("sb:uni:2", "绿皮书", "2018", "美国", "豆瓣 8.9", "电影"),
                                work("sb:uni:3", "侏罗纪公园", "1993", "美国", "豆瓣 8.3", "电影"),
                                work("sb:uni:4", "回到未来", "1985", "美国", "豆瓣 8.8", "电影"),
                                work("sb:uni:5", "谍影重重3", "2007", "美国", "豆瓣 8.8", "电影"),
                                work("sb:uni:6", "辛德勒的名单", "1993", "美国", "豆瓣 9.5", "电影"),
                                work("sb:uni:7", "速度与激情7", "2015", "美国", "豆瓣 8.4", "电影"),
                                work("sb:uni:8", "神偷奶爸", "2010", "美国", "豆瓣 8.7", "电影"),
                                work("sb:uni:9", "角斗士", "2000", "美国", "豆瓣 8.6", "电影"),
                                work("sb:uni:10", "逃出绝命镇", "2017", "美国", "豆瓣 7.8", "电影"))));
        list.add(
                new StudioBrand(
                        "studio_paramount",
                        TAB_FILM,
                        "派拉蒙影业",
                        "PARAMOUNT",
                        "",
                        EMBLEM_PLAIN_SERIF,
                        "银幕传奇与动作大片",
                        0xFF60A5FA,
                        0xFF162238,
                        0xFF0D1119,
                        false,
                        Arrays.asList(
                                work("sb:pm:1", "壮志凌云2：独行侠", "2022", "美国", "豆瓣 8.0", "电影"),
                                work("sb:pm:2", "阿甘正传", "1994", "美国", "豆瓣 9.5", "电影"),
                                work("sb:pm:3", "教父", "1972", "美国", "豆瓣 9.3", "电影"),
                                work("sb:pm:4", "楚门的世界", "1998", "美国", "豆瓣 9.4", "电影"),
                                work("sb:pm:5", "泰坦尼克号", "1997", "美国", "豆瓣 9.5", "电影"),
                                work("sb:pm:6", "碟中谍6：全面瓦解", "2018", "美国", "豆瓣 8.1", "电影"),
                                work("sb:pm:7", "禁闭岛", "2010", "美国", "豆瓣 8.9", "电影"),
                                work("sb:pm:8", "寂静之地", "2018", "美国", "豆瓣 6.3", "电影"),
                                work("sb:pm:9", "星际迷航", "2009", "美国", "豆瓣 8.1", "电影"),
                                work("sb:pm:10", "变形金刚", "2007", "美国", "豆瓣 8.4", "电影"))));
        list.add(
                new StudioBrand(
                        "studio_sony_dc",
                        TAB_FILM,
                        "索尼哥伦比亚 · DC",
                        "COLUMBIA",
                        "DC",
                        EMBLEM_SHIELD_PILL,
                        "超英多元宇宙与现代经典",
                        0xFF2563EB,
                        0xFF131D36,
                        0xFF0B0E18,
                        false,
                        Arrays.asList(
                                work("sb:sdc:1", "蜘蛛侠：纵横宇宙", "2023", "美国", "豆瓣 8.5", "电影"),
                                work("sb:sdc:2", "蜘蛛侠：平行宇宙", "2018", "美国", "豆瓣 8.6", "电影"),
                                work("sb:sdc:3", "肖申克的救赎", "1994", "美国", "豆瓣 9.7", "电影"),
                                work("sb:sdc:4", "新蝙蝠侠", "2022", "美国", "豆瓣 7.2", "电影"),
                                work("sb:sdc:5", "企鹅人", "2024", "美国", "豆瓣 8.7", "电视剧"),
                                work("sb:sdc:6", "守望者", "2009", "美国", "豆瓣 8.6", "电影"),
                                work("sb:sdc:7", "小妇人", "2019", "美国", "豆瓣 8.0", "电影"),
                                work("sb:sdc:8", "海王", "2018", "美国", "豆瓣 7.6", "电影"),
                                work("sb:sdc:9", "好莱坞往事", "2019", "美国", "豆瓣 7.3", "电影"),
                                work("sb:sdc:10", "社交网络", "2010", "美国", "豆瓣 8.2", "电影"))));

        // --- 2. 动画 (Pixar, Ghibli, DreamWorks, Disney, Chinese & Japanese Studios) ---
        list.add(
                new StudioBrand(
                        "studio_pixar",
                        TAB_ANIMATION,
                        "皮克斯",
                        "P I X A R",
                        "",
                        EMBLEM_WIDE_SPACED,
                        "以动画讲述成长与情感",
                        0xFF38BDF8,
                        0xFF221A3A,
                        0xFF101322,
                        true,
                        Arrays.asList(
                                work("sb:px:1", "头脑特工队2", "2024", "美国", "豆瓣 8.4", "动漫"),
                                work("sb:px:2", "寻梦环游记", "2017", "美国", "豆瓣 9.1", "动漫"),
                                work("sb:px:3", "心灵奇旅", "2020", "美国", "豆瓣 8.7", "动漫"),
                                work("sb:px:4", "机器人总动员", "2008", "美国", "豆瓣 9.3", "动漫"),
                                work("sb:px:5", "飞屋环游记", "2009", "美国", "豆瓣 9.1", "动漫"),
                                work("sb:px:6", "头脑特工队", "2015", "美国", "豆瓣 8.8", "动漫"),
                                work("sb:px:7", "玩具总动员3", "2010", "美国", "豆瓣 8.9", "动漫"),
                                work("sb:px:8", "疯狂元素城", "2023", "美国", "豆瓣 7.2", "动漫"),
                                work("sb:px:9", "超人总动员", "2004", "美国", "豆瓣 8.2", "动漫"),
                                work("sb:px:10", "料理鼠王", "2007", "美国", "豆瓣 8.5", "动漫"))));
        list.add(
                new StudioBrand(
                        "studio_dreamworks",
                        TAB_ANIMATION,
                        "梦工场动画",
                        "DreamWorks",
                        "",
                        EMBLEM_PLAIN_SERIF,
                        "奇幻冒险与合家欢动画",
                        0xFF3B82F6,
                        0xFF122744,
                        0xFF0B1320,
                        true,
                        Arrays.asList(
                                work("sb:dw:1", "荒野机器人", "2024", "美国", "豆瓣 8.0", "动漫"),
                                work("sb:dw:2", "驯龙高手", "2010", "美国", "豆瓣 8.8", "动漫"),
                                work("sb:dw:3", "功夫熊猫", "2008", "美国", "豆瓣 8.2", "动漫"),
                                work("sb:dw:4", "穿靴子的猫2", "2022", "美国", "豆瓣 8.2", "动漫"),
                                work("sb:dw:5", "疯狂原始人", "2013", "美国", "豆瓣 8.7", "动漫"),
                                work("sb:dw:6", "坏蛋联盟", "2022", "美国", "豆瓣 7.3", "动漫"),
                                work("sb:dw:7", "怪物史瑞克", "2001", "美国", "豆瓣 8.0", "动漫"),
                                work("sb:dw:8", "马达加斯加", "2005", "美国", "豆瓣 7.7", "动漫"),
                                work("sb:dw:9", "守护者联盟", "2012", "美国", "豆瓣 8.1", "动漫"),
                                work("sb:dw:10", "埃及王子", "1998", "美国", "豆瓣 8.6", "动漫"))));
        list.add(
                new StudioBrand(
                        "studio_ghibli",
                        TAB_ANIMATION,
                        "吉卜力工作室",
                        "STUDIO GHIBLI",
                        "",
                        EMBLEM_WIDE_SPACED,
                        "手绘动画的诗意与梦境",
                        0xFF34D399,
                        0xFF132E2B,
                        0xFF0D171A,
                        false,
                        Arrays.asList(
                                work("sb:gh:1", "千与千寻", "2001", "日本", "豆瓣 9.4", "动漫"),
                                work("sb:gh:2", "龙猫", "1988", "日本", "豆瓣 9.2", "动漫"),
                                work("sb:gh:3", "哈尔的移动城堡", "2004", "日本", "豆瓣 9.1", "动漫"),
                                work("sb:gh:4", "天空之城", "1986", "日本", "豆瓣 9.2", "动漫"),
                                work("sb:gh:5", "你想活出怎样的人生", "2023", "日本", "豆瓣 7.6", "动漫"),
                                work("sb:gh:6", "幽灵公主", "1997", "日本", "豆瓣 8.9", "动漫"),
                                work("sb:gh:7", "魔女宅急便", "1989", "日本", "豆瓣 8.7", "动漫"),
                                work("sb:gh:8", "悬崖上的金鱼姬", "2008", "日本", "豆瓣 8.6", "动漫"),
                                work("sb:gh:9", "侧耳倾听", "1995", "日本", "豆瓣 8.9", "动漫"),
                                work("sb:gh:10", "起风了", "2013", "日本", "豆瓣 8.2", "动漫"))));
        list.add(
                new StudioBrand(
                        "studio_disney_anim",
                        TAB_ANIMATION,
                        "迪士尼动画",
                        "Disney",
                        "",
                        EMBLEM_PLAIN_SERIF,
                        "童话魔法与音乐经典",
                        0xFF60A5FA,
                        0xFF112248,
                        0xFF0A1120,
                        false,
                        Arrays.asList(
                                work("sb:dsa:1", "疯狂动物城", "2016", "美国", "豆瓣 9.2", "动漫"),
                                work("sb:dsa:2", "冰雪奇缘", "2013", "美国", "豆瓣 8.5", "动漫"),
                                work("sb:dsa:3", "狮子王", "1994", "美国", "豆瓣 9.1", "动漫"),
                                work("sb:dsa:4", "超能陆战队", "2014", "美国", "豆瓣 8.7", "动漫"),
                                work("sb:dsa:5", "无敌破坏王", "2012", "美国", "豆瓣 8.7", "动漫"),
                                work("sb:dsa:6", "魔发奇缘", "2010", "美国", "豆瓣 8.3", "动漫"),
                                work("sb:dsa:7", "海洋奇缘", "2016", "美国", "豆瓣 7.7", "动漫"),
                                work("sb:dsa:8", "魔法满屋", "2021", "美国", "豆瓣 7.2", "动漫"),
                                work("sb:dsa:9", "花木兰", "1998", "美国", "豆瓣 8.0", "动漫"),
                                work("sb:dsa:10", "美女与野兽", "1991", "美国", "豆瓣 8.5", "动漫"))));
        list.add(
                new StudioBrand(
                        "studio_cn_anim",
                        TAB_ANIMATION,
                        "彩条屋 · 追光动画",
                        "LIGHT CHASER",
                        "国漫",
                        EMBLEM_SHIELD_PILL,
                        "东方神话与国漫新美学",
                        0xFFF59E0B,
                        0xFF2D1B10,
                        0xFF121015,
                        false,
                        Arrays.asList(
                                work("sb:cna:1", "哪吒之魔童闹海", "2025", "中国大陆", "豆瓣 8.5", "动漫"),
                                work("sb:cna:2", "长安三万里", "2023", "中国大陆", "豆瓣 8.3", "动漫"),
                                work("sb:cna:3", "哪吒之魔童降世", "2019", "中国大陆", "豆瓣 8.4", "动漫"),
                                work("sb:cna:4", "白蛇：缘起", "2019", "中国大陆", "豆瓣 7.8", "动漫"),
                                work("sb:cna:5", "罗小黑战记", "2019", "中国大陆", "豆瓣 8.0", "动漫"),
                                work("sb:cna:6", "雄狮少年", "2021", "中国大陆", "豆瓣 8.3", "动漫"),
                                work("sb:cna:7", "深海", "2023", "中国大陆", "豆瓣 7.2", "动漫"),
                                work("sb:cna:8", "西游记之大圣归来", "2015", "中国大陆", "豆瓣 8.3", "动漫"),
                                work("sb:cna:9", "凡人修仙传", "2020", "中国大陆", "豆瓣 8.6", "动漫"),
                                work("sb:cna:10", "剑来", "2024", "中国大陆", "豆瓣 8.2", "动漫"))));
        list.add(
                new StudioBrand(
                        "studio_jp_anime",
                        TAB_ANIMATION,
                        "日本动画名社",
                        "MAPPA · 京阿尼",
                        "",
                        EMBLEM_CLEAN_SANS,
                        "高燃作画与青春物语",
                        0xFFA855F7,
                        0xFF231538,
                        0xFF0E101C,
                        false,
                        Arrays.asList(
                                work("sb:jpa:1", "葬送的芙莉莲", "2023", "日本", "豆瓣 9.5", "动漫"),
                                work("sb:jpa:2", "进击的巨人 最终季", "2023", "日本", "豆瓣 9.4", "动漫"),
                                work("sb:jpa:3", "鬼灭之刃", "2019", "日本", "豆瓣 9.1", "动漫"),
                                work("sb:jpa:4", "间谍过家家", "2022", "日本", "豆瓣 8.9", "动漫"),
                                work("sb:jpa:5", "孤独摇滚！", "2022", "日本", "豆瓣 9.3", "动漫"),
                                work("sb:jpa:6", "紫罗兰永恒花园", "2018", "日本", "豆瓣 8.9", "动漫"),
                                work("sb:jpa:7", "迷宫饭", "2024", "日本", "豆瓣 9.2", "动漫"),
                                work("sb:jpa:8", "咒术回战", "2020", "日本", "豆瓣 8.5", "动漫"),
                                work("sb:jpa:9", "排球少年！！", "2014", "日本", "豆瓣 9.6", "动漫"),
                                work("sb:jpa:10", "你的名字。", "2016", "日本", "豆瓣 8.5", "动漫"))));

        // --- 3. 流媒体 (Netflix, HBO, Apple TV+, Domestic Streaming & Theaters) ---
        list.add(
                new StudioBrand(
                        "studio_netflix",
                        TAB_STREAMING,
                        "Netflix",
                        "NETFLIX",
                        "",
                        EMBLEM_BOLD_RED,
                        "跨越地域的流媒体故事",
                        0xFFE50914,
                        0xFF15292E,
                        0xFF0D1117,
                        true,
                        Arrays.asList(
                                work("sb:nf:1", "怪奇物语 第一季", "2016", "美国", "豆瓣 9.1", "电视剧"),
                                work("sb:nf:2", "黑暗荣耀", "2022", "韩国", "豆瓣 8.9", "电视剧"),
                                work("sb:nf:3", "爱，死亡和机器人 第一季", "2019", "美国", "豆瓣 9.2", "动漫"),
                                work("sb:nf:4", "鱿鱼游戏", "2021", "韩国", "豆瓣 7.7", "电视剧"),
                                work("sb:nf:5", "后翼弃兵", "2020", "美国", "豆瓣 9.0", "电视剧"),
                                work("sb:nf:6", "黑镜 第一季", "2011", "英国", "豆瓣 9.4", "电视剧"),
                                work("sb:nf:7", "赛博朋克：边缘行者", "2022", "日本", "豆瓣 9.0", "动漫"),
                                work("sb:nf:8", "王冠 第一季", "2016", "英国", "豆瓣 9.3", "电视剧"),
                                work("sb:nf:9", "黑白大厨", "2024", "韩国", "豆瓣 8.7", "综艺"),
                                work("sb:nf:10", "纸钞屋 第一季", "2017", "西班牙", "豆瓣 8.6", "电视剧"),
                                work("sb:nf:11", "毒枭 第一季", "2015", "美国", "豆瓣 9.3", "电视剧"))));
        list.add(
                new StudioBrand(
                        "studio_hbo",
                        TAB_STREAMING,
                        "HBO",
                        "H B O",
                        "",
                        EMBLEM_CLEAN_SANS,
                        "精品美剧与限定剧殿堂",
                        0xFFA1A1AA,
                        0xFF1F222A,
                        0xFF0E1015,
                        false,
                        Arrays.asList(
                                work("sb:hbo:1", "权力的游戏 第一季", "2011", "美国", "豆瓣 9.5", "电视剧"),
                                work("sb:hbo:2", "切尔诺贝利", "2019", "美国", "豆瓣 9.6", "电视剧"),
                                work("sb:hbo:3", "最后生还者 第一季", "2023", "美国", "豆瓣 9.1", "电视剧"),
                                work("sb:hbo:4", "继承之战 第四季", "2023", "美国", "豆瓣 9.4", "电视剧"),
                                work("sb:hbo:5", "龙之家族 第一季", "2022", "美国", "豆瓣 8.8", "电视剧"),
                                work("sb:hbo:6", "真探 第一季", "2014", "美国", "豆瓣 9.3", "电视剧"),
                                work("sb:hbo:7", "兄弟连", "2001", "美国", "豆瓣 9.6", "电视剧"),
                                work("sb:hbo:8", "西部世界 第一季", "2016", "美国", "豆瓣 8.9", "电视剧"),
                                work("sb:hbo:9", "白莲花度假村 第一季", "2021", "美国", "豆瓣 8.1", "电视剧"),
                                work("sb:hbo:10", "企鹅人", "2024", "美国", "豆瓣 8.7", "电视剧"))));
        list.add(
                new StudioBrand(
                        "studio_appletv",
                        TAB_STREAMING,
                        "Apple TV+",
                        "Apple TV+",
                        "",
                        EMBLEM_CLEAN_SANS,
                        "科幻美学与原创剧集",
                        0xFFE2E8F0,
                        0xFF1B2430,
                        0xFF0C0F14,
                        false,
                        Arrays.asList(
                                work("sb:atv:1", "人生切割术 第一季", "2022", "美国", "豆瓣 9.1", "电视剧"),
                                work("sb:atv:2", "流人 第一季", "2022", "英国", "豆瓣 8.7", "电视剧"),
                                work("sb:atv:3", "羊毛战记 第一季", "2023", "美国", "豆瓣 8.0", "电视剧"),
                                work("sb:atv:4", "泰德·拉索 第一季", "2020", "美国", "豆瓣 8.9", "电视剧"),
                                work("sb:atv:5", "暗物质", "2024", "美国", "豆瓣 7.9", "电视剧"),
                                work("sb:atv:6", "早间新闻 第一季", "2019", "美国", "豆瓣 8.6", "电视剧"),
                                work("sb:atv:7", "基地 第一季", "2021", "美国", "豆瓣 6.6", "电视剧"),
                                work("sb:atv:8", "空战群英", "2024", "美国", "豆瓣 8.0", "电视剧"),
                                work("sb:atv:9", "花月杀手", "2023", "美国", "豆瓣 7.3", "电影"),
                                work("sb:atv:10", "灰猎犬号", "2020", "美国", "豆瓣 8.2", "电影"))));
        list.add(
                new StudioBrand(
                        "studio_tencent_x",
                        TAB_STREAMING,
                        "腾讯视频 · X剧场",
                        "腾讯视频",
                        "X剧场",
                        EMBLEM_SHIELD_PILL,
                        "华语精品短剧集与热播大剧",
                        0xFF38BDF8,
                        0xFF13293D,
                        0xFF0C131D,
                        false,
                        Arrays.asList(
                                work("sb:tx:1", "漫长的季节", "2023", "中国大陆", "豆瓣 9.4", "电视剧"),
                                work("sb:tx:2", "繁花", "2023", "中国大陆", "豆瓣 8.7", "电视剧"),
                                work("sb:tx:3", "三体", "2023", "中国大陆", "豆瓣 8.7", "电视剧"),
                                work("sb:tx:4", "山花烂漫时", "2024", "中国大陆", "豆瓣 9.6", "电视剧"),
                                work("sb:tx:5", "庆余年 第二季", "2024", "中国大陆", "豆瓣 7.3", "电视剧"),
                                work("sb:tx:6", "开端", "2022", "中国大陆", "豆瓣 7.9", "电视剧"),
                                work("sb:tx:7", "梦华录", "2022", "中国大陆", "豆瓣 7.9", "电视剧"),
                                work("sb:tx:8", "现在就出发 第二季", "2024", "中国大陆", "豆瓣 8.6", "综艺"),
                                work("sb:tx:9", "喜人奇妙夜", "2024", "中国大陆", "豆瓣 8.0", "综艺"),
                                work("sb:tx:10", "欢颜", "2023", "中国大陆", "豆瓣 7.9", "电视剧"))));
        list.add(
                new StudioBrand(
                        "studio_iqiyi_mist",
                        TAB_STREAMING,
                        "爱奇艺 · 迷雾剧场",
                        "迷雾剧场",
                        "iQIYI",
                        EMBLEM_SHIELD_PILL,
                        "悬疑推理与人性深描",
                        0xFF10B981,
                        0xFF102A24,
                        0xFF0B1314,
                        false,
                        Arrays.asList(
                                work("sb:iq:1", "隐秘的角落", "2020", "中国大陆", "豆瓣 8.8", "电视剧"),
                                work("sb:iq:2", "沉默的真相", "2020", "中国大陆", "豆瓣 9.0", "电视剧"),
                                work("sb:iq:3", "我的阿勒泰", "2024", "中国大陆", "豆瓣 8.9", "电视剧"),
                                work("sb:iq:4", "狂飙", "2023", "中国大陆", "豆瓣 8.5", "电视剧"),
                                work("sb:iq:5", "唐朝诡事录之西行", "2024", "中国大陆", "豆瓣 8.6", "电视剧"),
                                work("sb:iq:6", "人世间", "2022", "中国大陆", "豆瓣 8.4", "电视剧"),
                                work("sb:iq:7", "风吹半夏", "2022", "中国大陆", "豆瓣 8.2", "电视剧"),
                                work("sb:iq:8", "追风者", "2024", "中国大陆", "豆瓣 7.8", "电视剧"),
                                work("sb:iq:9", "苍兰诀", "2022", "中国大陆", "豆瓣 8.1", "电视剧"),
                                work("sb:iq:10", "种地吧", "2023", "中国大陆", "豆瓣 9.0", "综艺"))));
        list.add(
                new StudioBrand(
                        "studio_mango_youku",
                        TAB_STREAMING,
                        "芒果TV · 白夜剧场",
                        "芒果TV",
                        "白夜",
                        EMBLEM_SHIELD_PILL,
                        "国民王牌综艺与硬核刑侦",
                        0xFFF97316,
                        0xFF2D1B12,
                        0xFF120F13,
                        false,
                        Arrays.asList(
                                work("sb:mgyk:1", "大侦探", "2024", "中国大陆", "豆瓣 8.4", "综艺"),
                                work("sb:mgyk:2", "花儿与少年·丝路季", "2023", "中国大陆", "豆瓣 9.2", "综艺"),
                                work("sb:mgyk:3", "边水往事", "2024", "中国大陆", "豆瓣 7.9", "电视剧"),
                                work("sb:mgyk:4", "白夜追凶", "2017", "中国大陆", "豆瓣 8.9", "电视剧"),
                                work("sb:mgyk:5", "觉醒年代", "2021", "中国大陆", "豆瓣 9.3", "电视剧"),
                                work("sb:mgyk:6", "甄嬛传", "2011", "中国大陆", "豆瓣 9.4", "电视剧"),
                                work("sb:mgyk:7", "长安十二时辰", "2019", "中国大陆", "豆瓣 8.1", "电视剧"),
                                work("sb:mgyk:8", "小巷人家", "2024", "中国大陆", "豆瓣 8.3", "电视剧"),
                                work("sb:mgyk:9", "新生", "2024", "中国大陆", "豆瓣 7.0", "电视剧"),
                                work("sb:mgyk:10", "新闻女王", "2023", "中国香港", "豆瓣 7.8", "电视剧"))));

        // --- 4. 华语 (Daylight, Enlight/DirtyMonkey, Bona/Emperor/HK, Sci-Fi & Classics) ---
        list.add(
                new StudioBrand(
                        "studio_daylight",
                        TAB_CHINESE,
                        "正午阳光",
                        "正午阳光",
                        "DAYLIGHT",
                        EMBLEM_SHIELD_PILL,
                        "华语现实主义与古装标杆",
                        0xFFF59E0B,
                        0xFF2B2013,
                        0xFF121114,
                        false,
                        Arrays.asList(
                                work("sb:dl:1", "琅琊榜", "2015", "中国大陆", "豆瓣 9.4", "电视剧"),
                                work("sb:dl:2", "父母爱情", "2014", "中国大陆", "豆瓣 9.4", "电视剧"),
                                work("sb:dl:3", "山海情", "2021", "中国大陆", "豆瓣 9.2", "电视剧"),
                                work("sb:dl:4", "大江大河", "2018", "中国大陆", "豆瓣 8.8", "电视剧"),
                                work("sb:dl:5", "知否知否应是绿肥红瘦", "2018", "中国大陆", "豆瓣 7.9", "电视剧"),
                                work("sb:dl:6", "小巷人家", "2024", "中国大陆", "豆瓣 8.3", "电视剧"),
                                work("sb:dl:7", "伪装者", "2015", "中国大陆", "豆瓣 8.6", "电视剧"),
                                work("sb:dl:8", "开端", "2022", "中国大陆", "豆瓣 7.9", "电视剧"),
                                work("sb:dl:9", "都挺好", "2019", "中国大陆", "豆瓣 7.7", "电视剧"),
                                work("sb:dl:10", "乔家的儿女", "2021", "中国大陆", "豆瓣 7.7", "电视剧"))));
        list.add(
                new StudioBrand(
                        "studio_enlight_monkey",
                        TAB_CHINESE,
                        "坏猴子 · 光线影业",
                        "坏猴子影业",
                        "ENLIGHT",
                        EMBLEM_SHIELD_PILL,
                        "当代华语作者与现实锋芒",
                        0xFFEF4444,
                        0xFF2C1519,
                        0xFF121015,
                        false,
                        Arrays.asList(
                                work("sb:em:1", "我不是药神", "2018", "中国大陆", "豆瓣 9.0", "电影"),
                                work("sb:em:2", "好东西", "2024", "中国大陆", "豆瓣 9.1", "电影"),
                                work("sb:em:3", "第二十条", "2024", "中国大陆", "豆瓣 7.5", "电影"),
                                work("sb:em:4", "宇宙探索编辑部", "2021", "中国大陆", "豆瓣 7.9", "电影"),
                                work("sb:em:5", "年会不能停！", "2023", "中国大陆", "豆瓣 8.1", "电影"),
                                work("sb:em:6", "奇迹·笨小孩", "2022", "中国大陆", "豆瓣 7.4", "电影"),
                                work("sb:em:7", "疯狂的石头", "2006", "中国大陆", "豆瓣 8.6", "电影"),
                                work("sb:em:8", "无人区", "2013", "中国大陆", "豆瓣 8.4", "电影"),
                                work("sb:em:9", "孤注一掷", "2023", "中国大陆", "豆瓣 6.9", "电影"),
                                work("sb:em:10", "人生大事", "2022", "中国大陆", "豆瓣 7.3", "电影"))));
        list.add(
                new StudioBrand(
                        "studio_hk_bona",
                        TAB_CHINESE,
                        "英皇 · 博纳港片殿堂",
                        "港片黄金厂牌",
                        "",
                        EMBLEM_PLAIN_SERIF,
                        "港产警匪美学与时代大片",
                        0xFFEC4899,
                        0xFF2A1424,
                        0xFF100E16,
                        false,
                        Arrays.asList(
                                work("sb:hk:1", "无间道", "2002", "中国香港", "豆瓣 9.3", "电影"),
                                work("sb:hk:2", "破·地狱", "2024", "中国香港", "豆瓣 8.4", "电影"),
                                work("sb:hk:3", "九龙城寨之围城", "2024", "中国香港", "豆瓣 7.5", "电影"),
                                work("sb:hk:4", "无双", "2018", "中国香港", "豆瓣 8.0", "电影"),
                                work("sb:hk:5", "让子弹飞", "2010", "中国大陆", "豆瓣 9.0", "电影"),
                                work("sb:hk:6", "霸王别姬", "1993", "中国香港", "豆瓣 9.6", "电影"),
                                work("sb:hk:7", "功夫", "2004", "中国香港", "豆瓣 8.8", "电影"),
                                work("sb:hk:8", "红海行动", "2018", "中国大陆", "豆瓣 8.2", "电影"),
                                work("sb:hk:9", "怒火·重案", "2021", "中国香港", "豆瓣 7.2", "电影"),
                                work("sb:hk:10", "英雄本色", "1986", "中国香港", "豆瓣 8.6", "电影"))));
        list.add(
                new StudioBrand(
                        "studio_cn_scifi",
                        TAB_CHINESE,
                        "中影 · 郭帆重工业",
                        "中国电影",
                        "CFC",
                        EMBLEM_SHIELD_PILL,
                        "中国科幻重工业与史诗大片",
                        0xFF38BDF8,
                        0xFF122338,
                        0xFF0B1018,
                        false,
                        Arrays.asList(
                                work("sb:cf:1", "流浪地球2", "2023", "中国大陆", "豆瓣 8.3", "电影"),
                                work("sb:cf:2", "流浪地球", "2019", "中国大陆", "豆瓣 7.9", "电影"),
                                work("sb:cf:3", "封神第一部：朝歌风云", "2023", "中国大陆", "豆瓣 7.8", "电影"),
                                work("sb:cf:4", "独行月球", "2022", "中国大陆", "豆瓣 6.6", "电影"),
                                work("sb:cf:5", "万里归途", "2022", "中国大陆", "豆瓣 7.2", "电影"),
                                work("sb:cf:6", "长津湖", "2021", "中国大陆", "豆瓣 7.4", "电影"),
                                work("sb:cf:7", "只此青绿", "2024", "中国大陆", "豆瓣 8.0", "电影"),
                                work("sb:cf:8", "抓娃娃", "2024", "中国大陆", "豆瓣 7.1", "电影"),
                                work("sb:cf:9", "周处除三害", "2023", "中国台湾", "豆瓣 8.1", "电影"),
                                work("sb:cf:10", "刺杀小说家", "2021", "中国大陆", "豆瓣 6.5", "电影"))));
        return Collections.unmodifiableList(list);
    }

    /** Returns matching studio brands for one of {@code TAB_ALL .. TAB_CHINESE}. */
    static List<StudioBrand> brandsForTab(int tab, int maxCount) {
        List<StudioBrand> out = new ArrayList<>();
        if (tab == TAB_ALL) {
            for (StudioBrand b : ALL_BRANDS) {
                if (b.featuredInAll) {
                    out.add(b);
                    if (maxCount > 0 && out.size() >= maxCount) return out;
                }
            }
            if (maxCount <= 0) {
                for (StudioBrand b : ALL_BRANDS) {
                    if (!b.featuredInAll) out.add(b);
                }
            }
            return out;
        }
        for (StudioBrand b : ALL_BRANDS) {
            if (b.boardTab == tab) {
                out.add(b);
                if (maxCount > 0 && out.size() >= maxCount) break;
            }
        }
        return out;
    }

    /**
     * Maps any Home category chip name (e.g. {@code 电影}, {@code 连续剧/电视剧}, {@code 动漫}, {@code 综艺},
     * {@code 国产/港剧}) to the matching Studio showcase board tab.
     */
    static int resolveBoardTabForCategoryName(String categoryName) {
        if (categoryName == null || categoryName.trim().isEmpty()) return TAB_ALL;
        String low = categoryName.trim().toLowerCase(Locale.ROOT);
        if (low.contains("漫")
                || low.contains("动画")
                || low.contains("番")
                || low.contains("少儿")
                || low.contains("卡通")
                || low.contains("anime")) {
            return TAB_ANIMATION;
        }
        if (low.contains("国产")
                || low.contains("华语")
                || low.contains("大陆")
                || low.contains("内地")
                || low.contains("港")
                || low.contains("粤")
                || low.contains("台")) {
            return TAB_CHINESE;
        }
        if (low.contains("剧")
                || low.contains("连续")
                || low.contains("综")
                || low.contains("真人秀")
                || low.contains("流媒体")
                || low.contains("美")
                || low.contains("韩")
                || low.contains("日")
                || low.contains("英")
                || low.contains("海外")) {
            return TAB_STREAMING;
        }
        if (low.contains("影")
                || low.contains("片")
                || low.contains("动作")
                || low.contains("科幻")
                || low.contains("喜剧")
                || low.contains("恐怖")
                || low.contains("悬疑")
                || low.contains("爱情")
                || low.contains("战争")) {
            return TAB_FILM;
        }
        return TAB_ALL;
    }

    static String sectionTitleForBoardTab(int tab) {
        switch (tab) {
            case TAB_FILM:
                return "影视大厂专题";
            case TAB_ANIMATION:
                return "动画名社专题";
            case TAB_STREAMING:
                return "剧集与流媒体厂牌";
            case TAB_CHINESE:
                return "华语影业厂牌";
            default:
                return "各大影业与厂牌专题";
        }
    }

    static String resolvedBrandArtworkSignature() {
        int resolved = 0;
        for (StudioBrand b : ALL_BRANDS) {
            if (!b.items.isEmpty()) {
                Cms.Video lead = b.items.get(0);
                String p = MobileCuratedDiscovery.peekResolvedPoster(lead.id);
                if (!p.isEmpty()) {
                    lead.poster = p;
                    resolved++;
                }
            }
        }
        return "sb:" + activeHomeTab + ":" + resolved;
    }

    private static void syncResolvedPosters(StudioBrand brand) {
        if (brand == null) return;
        for (Cms.Video v : brand.items) {
            if (v != null && (v.poster == null || v.poster.isEmpty())) {
                String p = MobileCuratedDiscovery.peekResolvedPoster(v.id);
                if (!p.isEmpty()) v.poster = p;
            }
        }
    }

    /** Renders the main Home curated Studio &amp; Brand Showcase section (with 5 category pills). */
    static void renderHomeCuratedShowcase(
            final MainActivity a,
            final LinearLayout host,
            final Cms.Site curatedSite,
            final boolean hasUserSources,
            final int padHDp,
            final float stageWidthDp) {
        if (a == null || host == null || a.privateMode) return;
        final MobileTheme.Palette p = MobileTheme.of(a);

        // Filter pills row: 全部 | 影视 | 动画 | 流媒体 | 华语
        HorizontalScrollView pillScroll = new HorizontalScrollView(a);
        pillScroll.setHorizontalScrollBarEnabled(false);
        pillScroll.setClipToPadding(false);
        pillScroll.setPadding(a.dp(padHDp), 0, a.dp(padHDp), a.dp(10));
        final LinearLayout pillRow = a.row();
        pillScroll.addView(pillRow);
        host.addView(pillScroll, new LinearLayout.LayoutParams(-1, -2));

        final LinearLayout gridHost = a.vertical();
        gridHost.setTag("home-studio-brands-grid");
        gridHost.setPadding(a.dp(padHDp), 0, a.dp(padHDp), a.dp(6));
        host.addView(gridHost, new LinearLayout.LayoutParams(-1, -2));

        final int cols = stageWidthDp >= 640f ? 3 : 2;
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] =
                () -> {
                    pillRow.removeAllViews();
                    for (int i = 0; i < TAB_LABELS.length; i++) {
                        final int tabIdx = i;
                        boolean active = tabIdx == activeHomeTab;
                        TextView chip = a.text(TAB_LABELS[i], 12.5f, active ? p.accent : p.textSecondary);
                        chip.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
                        chip.setPadding(a.dp(13), a.dp(5.5f), a.dp(13), a.dp(5.5f));
                        int fill =
                                active
                                        ? MobileTheme.blend(
                                                p.bgCard, p.accent, p.isDark ? 0.25f : 0.14f)
                                        : p.pillUnselectedFill;
                        chip.setBackground(a.bg(fill, 999));
                        MobileMotion.bindPress(chip, 0.94f);
                        chip.setOnClickListener(
                                v -> {
                                    if (activeHomeTab != tabIdx) {
                                        activeHomeTab = tabIdx;
                                        rebuild[0].run();
                                    }
                                });
                        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, -2);
                        cLp.rightMargin = a.dp(8);
                        pillRow.addView(chip, cLp);
                    }
                    ImageLoader.detachImageViews(gridHost);
                    gridHost.removeAllViews();
                    List<StudioBrand> brands = brandsForTab(activeHomeTab, cols * 2 + (cols == 2 ? 2 : 0));
                    populateBrandGrid(a, gridHost, curatedSite, brands, cols, hasUserSources);
                };
        rebuild[0].run();
    }

    /**
     * Renders a contextual 2-column (or 3-column on tablet) Studio &amp; Brand showcase strip at
     * the top of a specific Home category board ({@code 电影}, {@code 电视剧}, {@code 动漫}, {@code 综艺},
     * {@code 华语}...).
     */
    static void renderCategoryBoardStrip(
            final MainActivity a,
            final LinearLayout host,
            final String categoryName,
            final boolean hasUserSources,
            final int padHPx,
            final int stageWidthPx) {
        if (host == null) return;
        if (a == null
                || a.privateMode
                || categoryName == null
                || categoryName.trim().isEmpty()
                || !MobileHomeSections.isVisible(a, MobileHomeSections.ID_STUDIO_GALLERIES)) {
            ImageLoader.detachImageViews(host);
            host.removeAllViews();
            host.setVisibility(View.GONE);
            host.setTag(null);
            return;
        }
        final int boardTab = resolveBoardTabForCategoryName(categoryName);
        float density = Math.max(1f, a.getResources().getDisplayMetrics().density);
        float stageDp = (stageWidthPx > 0 ? stageWidthPx : a.windowWidth()) / density;
        final int cols = stageDp >= 640f ? 3 : 2;
        String renderKey = boardTab + "|" + cols + "|" + padHPx + "|" + MobileTheme.of(a).isDark;
        if (renderKey.equals(host.getTag()) && host.getChildCount() > 0) {
            host.setVisibility(View.VISIBLE);
            return;
        }
        host.setTag(renderKey);
        ImageLoader.detachImageViews(host);
        host.removeAllViews();
        host.setVisibility(View.VISIBLE);
        host.setPadding(padHPx, a.dp(4), padHPx, a.dp(10));

        final MobileTheme.Palette p = MobileTheme.of(a);
        final Cms.Site curatedSite = MobileCuratedDiscovery.curatedSiteSentinel();

        LinearLayout header = a.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, a.dp(2), 0, a.dp(8));

        TextView title = a.text(sectionTitleForBoardTab(boardTab), 15.5f, p.textPrimary);
        title.setTypeface(null, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout moreBtn = a.row();
        moreBtn.setGravity(Gravity.CENTER_VERTICAL);
        TextView moreTv = a.text("全部厂牌", 12f, p.textSecondary);
        moreBtn.addView(moreTv);
        MobileIcons.IconView chev =
                MobileIcons.create(a, MobileIcons.IC_CHEVRON_RIGHT, 12.5f, p.textTertiary);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(a.dp(12.5f), a.dp(12.5f));
        chLp.leftMargin = a.dp(2);
        moreBtn.addView(chev, chLp);
        MobileMotion.bindPress(moreBtn, 0.94f);
        moreBtn.setOnClickListener(
                v -> openFullDirectorySheet(a, curatedSite, hasUserSources, boardTab));
        header.addView(moreBtn, new LinearLayout.LayoutParams(-2, -2));
        host.addView(header, new LinearLayout.LayoutParams(-1, -2));

        List<StudioBrand> subset = brandsForTab(boardTab, cols * 2);
        populateBrandGrid(a, host, curatedSite, subset, cols, hasUserSources);
    }

    private static void populateBrandGrid(
            final MainActivity a,
            final LinearLayout gridHost,
            final Cms.Site curatedSite,
            final List<StudioBrand> brands,
            final int cols,
            final boolean hasUserSources) {
        if (brands == null || brands.isEmpty()) return;
        int gapPx = a.dp(11);
        int cardHPx = a.dp(cols >= 3 ? 156 : 166);
        LinearLayout currentRow = null;
        for (int i = 0; i < brands.size(); i++) {
            if (i % cols == 0) {
                currentRow = a.row();
                currentRow.setBaselineAligned(false);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) rLp.topMargin = gapPx;
                gridHost.addView(currentRow, rLp);
            }
            StudioBrand brand = brands.get(i);
            View card = buildStudioShowcaseCard(a, curatedSite, brand, cardHPx, i, hasUserSources);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, cardHPx, 1f);
            if (i % cols < cols - 1) cLp.rightMargin = gapPx;
            currentRow.addView(card, cLp);
        }
        int rem = brands.size() % cols;
        if (rem != 0 && currentRow != null) {
            for (int k = rem; k < cols; k++) {
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, cardHPx, 1f);
                if (k < cols - 1) bLp.rightMargin = gapPx;
                currentRow.addView(new View(a), bLp);
            }
        }
    }

    private static View buildStudioShowcaseCard(
            final MainActivity a,
            final Cms.Site curatedSite,
            final StudioBrand brand,
            final int cardHPx,
            final int index,
            final boolean hasUserSources) {
        FrameLayout card = new FrameLayout(a);
        card.setTag("studio-brand-card:" + brand.id);
        card.setClipToOutline(true);
        GradientDrawable bg =
                new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[] {brand.gradStart, brand.gradEnd});
        bg.setCornerRadius(a.dp(20));
        bg.setStroke(MobileTheme.hairlinePx(a), 0x26FFFFFF);
        card.setBackground(bg);
        UiCompat.setElevation(card, a.dp(3f));

        // 1. Full-bleed atmospheric movie/show artwork
        syncResolvedPosters(brand);
        if (!brand.items.isEmpty()) {
            ImageView backdrop = new ImageView(a);
            backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
            backdrop.setAlpha(0.88f);
            card.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
            ImageLoader.posterWithTitleFallback(
                    a, brand.items.get(0), backdrop, false, a.dp(320), cardHPx + a.dp(40));
        }

        // 2. Soft top & deep bottom cinema gradient scrim so wordmark & bottom copy pop cleanly
        View scrim = new View(a);
        scrim.setBackground(
                new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[] {
                            MobileTheme.withAlpha(brand.gradStart, 0x42),
                            0x38000000,
                            MobileTheme.withAlpha(brand.gradEnd, 0xBF),
                            MobileTheme.withAlpha(brand.gradEnd, 0xF2)
                        }));
        card.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        // 3. Center-upper Studio Wordmark / Brand Emblem overlay (1:1 图3 aesthetic)
        View emblem = buildStudioEmblemOverlay(a, brand);
        FrameLayout.LayoutParams eLp =
                new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        eLp.topMargin = a.dp(28);
        eLp.leftMargin = a.dp(10);
        eLp.rightMargin = a.dp(10);
        card.addView(emblem, eLp);

        // 4. Bottom-left 3-tier editorial metadata: Chinese title + tagline + "精选 N 部"
        LinearLayout metaCol = a.vertical();
        metaCol.setPadding(a.dp(13), a.dp(8), a.dp(12), a.dp(12));

        TextView cnTitle = a.text(brand.cnTitle, 16f, Color.WHITE);
        cnTitle.setTypeface(null, Typeface.BOLD);
        cnTitle.setSingleLine(true);
        cnTitle.setEllipsize(TextUtils.TruncateAt.END);
        cnTitle.setShadowLayer(a.dp(6), 0f, a.dp(1.5f), 0x80000000);
        metaCol.addView(cnTitle);

        TextView tagline = a.text(brand.tagline, 11.2f, 0xCCFFFFFF);
        tagline.setSingleLine(true);
        tagline.setEllipsize(TextUtils.TruncateAt.END);
        tagline.setPadding(0, a.dp(2), 0, 0);
        metaCol.addView(tagline);

        TextView countTv = a.text("精选 " + brand.items.size() + " 部", 10.5f, 0x9EFFFFFF);
        countTv.setSingleLine(true);
        countTv.setPadding(0, a.dp(2), 0, 0);
        metaCol.addView(countTv);

        card.addView(metaCol, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        final int style =
                (index % 2 == 0)
                        ? MobileCuratedWallScreen.STYLE_BLACK_HOLE_VORTEX
                        : MobileCuratedWallScreen.STYLE_TETRIS_TUMBLE;
        MobileMotion.bindPress(card, 0.96f);
        card.setOnClickListener(
                v -> {
                    syncResolvedPosters(brand);
                    MobileCuratedWallScreen.open(
                            a,
                            curatedSite,
                            brand.cnTitle,
                            brand.tagline,
                            brand.accentColor,
                            brand.items,
                            hasUserSources,
                            style);
                });
        return card;
    }

    private static View buildStudioEmblemOverlay(MainActivity a, StudioBrand brand) {
        if (brand.emblemStyle == EMBLEM_RED_BOX_SPLIT) {
            LinearLayout row = a.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView box = a.text(brand.logoPrimary, 14.5f, Color.WHITE);
            box.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
            box.setPadding(a.dp(6), a.dp(1.5f), a.dp(6), a.dp(1.5f));
            box.setBackground(a.bg(0xFFE62429, 3));
            row.addView(box);
            if (!brand.logoSecondary.isEmpty()) {
                TextView sec = a.text(brand.logoSecondary, 13.5f, Color.WHITE);
                sec.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
                sec.setShadowLayer(a.dp(8), 0f, a.dp(2), 0xB0000000);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-2, -2);
                sLp.leftMargin = a.dp(4);
                row.addView(sec, sLp);
            }
            return row;
        }
        if (brand.emblemStyle == EMBLEM_BOLD_RED) {
            TextView tv = a.text(brand.logoPrimary, 21f, 0xFFE50914);
            tv.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
            if (Build.VERSION.SDK_INT >= 21) tv.setLetterSpacing(0.08f);
            tv.setShadowLayer(a.dp(10), 0f, a.dp(2), 0xCC000000);
            return tv;
        }
        if (brand.emblemStyle == EMBLEM_WIDE_SPACED) {
            TextView tv = a.text(brand.logoPrimary, 16.5f, 0xF2FFFFFF);
            tv.setTypeface(Typeface.SERIF, Typeface.BOLD);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            if (Build.VERSION.SDK_INT >= 21) tv.setLetterSpacing(0.14f);
            tv.setShadowLayer(a.dp(10), 0f, a.dp(2), 0xBF000000);
            return tv;
        }
        if (brand.emblemStyle == EMBLEM_SHIELD_PILL) {
            LinearLayout row = a.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(a.dp(9), a.dp(3.5f), a.dp(9), a.dp(3.5f));
            GradientDrawable pill = a.bg(0x66000000, 999);
            pill.setStroke(MobileTheme.hairlinePx(a), MobileTheme.withAlpha(brand.accentColor, 0x99));
            row.setBackground(pill);
            if (!brand.logoSecondary.isEmpty()) {
                TextView tag = a.text(brand.logoSecondary, 10.5f, brand.accentColor);
                tag.setTypeface(null, Typeface.BOLD);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-2, -2);
                tLp.rightMargin = a.dp(5);
                row.addView(tag, tLp);
            }
            TextView main = a.text(brand.logoPrimary, 13f, Color.WHITE);
            main.setTypeface(null, Typeface.BOLD);
            main.setSingleLine(true);
            main.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(main);
            return row;
        }
        TextView tv =
                a.text(
                        brand.logoPrimary,
                        brand.logoPrimary.length() <= 4 ? 25f : 18.5f,
                        0xF5FFFFFF);
        tv.setTypeface(
                brand.emblemStyle == EMBLEM_PLAIN_SERIF ? Typeface.SERIF : Typeface.SANS_SERIF,
                Typeface.BOLD);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setShadowLayer(a.dp(10), 0f, a.dp(2), 0xBF000000);
        return tv;
    }

    static void openFullDirectorySheet(
            final MainActivity a, final Cms.Site curatedSite, final boolean hasUserSources) {
        openFullDirectorySheet(a, curatedSite, hasUserSources, activeHomeTab);
    }

    /** Full-screen modal Studio &amp; Brand Directory with sticky 5-category top bar. */
    static void openFullDirectorySheet(
            final MainActivity a,
            final Cms.Site curatedSite,
            final boolean hasUserSources,
            final int initialTab) {
        if (a == null
                || a.isFinishing()
                || (Build.VERSION.SDK_INT >= 17 && a.isDestroyed())
                || a.privateMode) return;
        final MobileTheme.Palette p = MobileTheme.of(a);
        final Dialog dlg = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar);
        Window w = dlg.getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            if (Build.VERSION.SDK_INT >= 21) {
                w.setStatusBarColor(Color.TRANSPARENT);
                w.setNavigationBarColor(p.bgCanvas);
            }
            w.getDecorView().setTag(MobileBottomSheet.DRAWER_TAG);
        }

        LinearLayout root = a.vertical();
        root.setBackgroundColor(p.bgCanvas);
        root.setPadding(0, a.statusBarHeight() + a.dp(8), 0, a.navigationBarHeight());

        LinearLayout topBar = a.row();
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(10));

        FrameLayout backBtn = new FrameLayout(a);
        backBtn.setBackground(MobileTheme.pillBg(a, false, 999));
        MobileIcons.IconView backIc =
                MobileIcons.create(a, MobileIcons.IC_BACK, 18f, p.textPrimary);
        backIc.setStrokeWidthUnits(2.2f);
        backBtn.addView(backIc, new FrameLayout.LayoutParams(a.dp(18), a.dp(18), Gravity.CENTER));
        MobileMotion.bindPress(backBtn, 0.92f);
        backBtn.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(a.dp(36), a.dp(36));
        bLp.rightMargin = a.dp(12);
        topBar.addView(backBtn, bLp);

        TextView heading = a.text("厂牌 · 各大影业专题", 20f, p.textPrimary);
        heading.setTypeface(null, Typeface.BOLD);
        topBar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView tabHsv = new HorizontalScrollView(a);
        tabHsv.setHorizontalScrollBarEnabled(false);
        tabHsv.setClipToPadding(false);
        tabHsv.setPadding(a.dp(16), a.dp(2), a.dp(16), a.dp(10));
        final LinearLayout tabRow = a.row();
        tabHsv.addView(tabRow);
        root.addView(tabHsv, new LinearLayout.LayoutParams(-1, -2));

        final ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        final LinearLayout gridWrap = a.vertical();
        gridWrap.setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(28));
        sv.addView(gridWrap, new ScrollView.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        float density = Math.max(1f, a.getResources().getDisplayMetrics().density);
        final int cols = (a.windowWidth() / density) >= 640f ? 3 : 2;
        final int[] curTab = {
            initialTab >= TAB_ALL && initialTab <= TAB_CHINESE ? initialTab : TAB_ALL
        };
        final Runnable[] renderSheet = new Runnable[1];
        renderSheet[0] =
                () -> {
                    tabRow.removeAllViews();
                    for (int i = 0; i < TAB_LABELS.length; i++) {
                        final int idx = i;
                        boolean sel = idx == curTab[0];
                        TextView pill = a.text(TAB_LABELS[i], 13.5f, sel ? p.accent : p.textSecondary);
                        pill.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
                        pill.setPadding(a.dp(16), a.dp(7), a.dp(16), a.dp(7));
                        int fill =
                                sel
                                        ? MobileTheme.blend(
                                                p.bgCard, p.accent, p.isDark ? 0.25f : 0.14f)
                                        : p.pillUnselectedFill;
                        pill.setBackground(a.bg(fill, 999));
                        MobileMotion.bindPress(pill, 0.94f);
                        pill.setOnClickListener(
                                v -> {
                                    if (curTab[0] != idx) {
                                        curTab[0] = idx;
                                        sv.scrollTo(0, 0);
                                        renderSheet[0].run();
                                    }
                                });
                        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(-2, -2);
                        pLp.rightMargin = a.dp(8);
                        tabRow.addView(pill, pLp);
                    }
                    ImageLoader.detachImageViews(gridWrap);
                    gridWrap.removeAllViews();
                    List<StudioBrand> list = brandsForTab(curTab[0], 0);
                    populateBrandGrid(a, gridWrap, curatedSite, list, cols, hasUserSources);
                };
        renderSheet[0].run();

        dlg.setContentView(root);
        dlg.show();
        MobileMotion.animateScreenReveal(root, false);
    }
}
