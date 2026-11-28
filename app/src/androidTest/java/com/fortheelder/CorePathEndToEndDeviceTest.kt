package com.fortheelder

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fortheelder.core.AppContainer
import com.fortheelder.data.prefs.AppSettings
import com.fortheelder.data.prefs.FontSize
import com.fortheelder.domain.play.CardWords
import com.fortheelder.domain.play.FindPair
import com.fortheelder.domain.play.KindWords
import com.fortheelder.domain.play.Memory
import com.fortheelder.domain.play.MemoryRound
import com.fortheelder.domain.play.OddEvenGrid
import com.fortheelder.domain.play.OddOne
import com.fortheelder.domain.play.OrderRound
import com.fortheelder.domain.play.PlayHint
import com.fortheelder.domain.play.ReverseGrid
import com.fortheelder.domain.play.SameKind
import com.fortheelder.domain.play.SameKindRound
import com.fortheelder.domain.play.SchulteGrid
import com.fortheelder.domain.play.SubtractRound
import com.fortheelder.domain.play.SubtractSeven
import com.fortheelder.ui.common.CommonVoice
import com.fortheelder.ui.home.HomeVoice
import com.fortheelder.ui.onboard.OnboardVoice
import com.fortheelder.ui.play.PlayVoice
import com.fortheelder.ui.settings.SettingsVoice
import com.fortheelder.ui.talk.TalkVoice
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * 从**真入口**走一遍核心链路（AC-01.1 / 完成判据）。
 *
 * ## 这一条补的是哪一块缺口
 *
 * 全仓三十个 `androidTest` 都自己挂 `createComposeRule()`，自己把 `MainNav(container = 自己的容器)`
 * 摆进组合里。这带来一个看不见的盲区：**没有任何一例走过真 `MainActivity`、真 `ElderApp` 容器、
 * 真 `AppRoot`、真 `MainNav` 这一条装配线**。把 `AndroidManifest.xml` 里的 Activity 改名、
 * 把 `MainActivity` 里的 `AppRoot(container)` 换成别的根、把 `ElderApp.onCreate` 里
 * `startProcessWork()` 删掉——726 个单测加 172 个设备用例全绿，装到手机上却是打不开或者空屏。
 *
 * 本类只用 `createAndroidComposeRule<MainActivity>()`：Activity 由系统按清单拉起来，
 * 组合树是应用自己那份，容器是应用 `Application.onCreate` 里建的那个。
 *
 * ## 代价必须说清楚
 *
 * 它**故意**用这台设备上**应用真正的那份库与偏好**（`elder.db` 与两份 DataStore），
 * 不像其它三十个类那样各自注入文件名与 DataStore。这是"证明真入口"的代价，不是疏忽：
 * 换了名字就证明不了清单与 `Application` 那一层。
 *
 * 收尾用**产品自己的** `AllDataEraser`（与设置页「清空全部数据」同一个对象）把真存储抹回起点。
 * 这条兜底不是事务：用例**中途崩掉**（进程被杀、断言抛出后收尾也抛）就会在设备上留下半截状态。
 * 这是真实残余，写在这里而不是假装没有。R28/R29 那条「屏幕级用例不许动真数据」的口径仍然成立，
 * 本类是有理由的例外——它要证的东西只有真入口能给。
 *
 * ## 十一例都从"刚装好"起步
 *
 * 外层规则 `真存储从零起步` 在 Activity 起来**之前**抹一次真存储，并核 `onboardingDone == false`；
 * 用例跑完再抹一次并核干净。所以十一例互不依赖、也不依赖执行顺序。
 * 摆起点只能放在**外层规则**里，不能放 `@Before`：JUnit 的规则 `before` 跑在 `@Before` 之前，
 * 而 `createAndroidComposeRule` 在它自己的 `before` 里就把 Activity 拉起来了——
 * 放进 `@Before` 就变成"先起界面、再擦数据"，界面还停在旧状态上。
 */
@RunWith(AndroidJUnit4::class)
class CorePathEndToEndDeviceTest {

    /** 它自己不挂 `@get:Rule`：由下面的 `rules` 包住，收尾顺序才由那条链说了算。 */
    private val compose = createAndroidComposeRule<MainActivity>()

    private val 真应用: ElderApp
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ElderApp

    private val 真容器: AppContainer
        get() = 真应用.container

    /**
     * 摆起点那一步排在组合规则**外面**：真存储先被抹干净，之后才轮到 Activity 起来。
     * 顺序反了这一例就失去意义（界面会按旧数据渲染）。
     */
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(真存储从零起步 { 真容器 }).around(compose)

    // ---- 第一例：清单里那个启动项真的是这份应用的入口 ----

    /**
     * 从系统那里问出来：这个包点开之后拿到的到底是不是 [MainActivity]。
     *
     * 问的是 `PackageManager`，不是自己 `new` 一个：清单改名、`intent-filter` 被删、
     * 多出一个转发用的壳 Activity，都只有从系统这一侧看得见。
     */
    private fun 清单里的启动项(): List<String> {
        val 仪器 = InstrumentationRegistry.getInstrumentation()
        val 包名 = 仪器.targetContext.packageName
        val 意图 = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(包名)
        return 仪器.targetContext.packageManager
            .queryIntentActivities(意图, 0)
            .map { it.activityInfo.name }
    }

    @Test
    fun 真入口是清单里那个启动项() {
        val 名单 = 清单里的启动项()
        assertTrue(
            "清单里没把 MainActivity 登记成启动项，问系统拿到的名单是 $名单",
            名单.contains(MainActivity::class.java.name),
        )
        assertEquals(
            "拉起来的不该是别的 Activity",
            MainActivity::class.java,
            compose.activity.javaClass,
        )

        // 对话页与游戏页的表头分别是「说两句」「玩一会儿」，首页那两条入口的按钮文字也长得像，
        // 但整串相等才算命中（`onAllNodesWithText` 默认不做子串），所以下面数出来的是它们各自的根。
        等首屏出现()
        assertTrue("引导第一页该有应用名表头", count(CommonVoice.appTitle) > 0)
        assertTrue("引导第一页该讲它现在会做的", count(OnboardVoice.doesSection) > 0)
        assertTrue("引导第一页该讲它不会做的", count(OnboardVoice.wontSection) > 0)
        assertTrue("引导第一页该有往下走的按钮", count(OnboardVoice.nextButton) > 0)

        // 同一帧上，首页三个入口**一个都不该在**：闸门是 `AppRoot` 按 onboardingDone 分的，
        // 而这一刻真偏好里的 onboardingDone 是被外层规则核过的 false。
        assertEquals("引导没走完，首页的第一个入口不该在", 0, count(HomeVoice.talkAction))
        assertEquals("引导没走完，首页的第二个入口不该在", 0, count(HomeVoice.playAction))
        assertEquals("引导没走完，首页的设置入口不该在", 0, count(HomeVoice.settingsAction))
    }

    // ---- 第二例：引导走完之后，称呼与字号真的躺在真偏好里 ----

    /**
     * 走完三页之后不看界面，直接去读**真 DataStore**。
     *
     * 界面翻到首页只说明 `onboardingDone` 落盘了；称呼、字号、采集开关是在它**之前**的四笔写入。
     * 四笔都走同一个 `SettingsStore`，而首页要靠 `completeOnboarding()` 那最后一笔才翻过去——
     * 所以首页一出现，前三笔必然已在同一份快照里。这里把这条不变量当断言写下来。
     */
    @Test
    fun 走完引导三页称呼和字号落进真存储() {
        val 称呼 = "老王"

        等首屏出现()
        tapPinned(OnboardVoice.nextButton)

        compose.waitUntil(TIMEOUT_MILLIS) { count(OnboardVoice.page2Title) > 0 }
        assertTrue("第二页该问怎么称呼您", count(CommonVoice.addressQuestion) > 0)
        assertTrue("第二页该有字号那一栏", count(CommonVoice.fontSection) > 0)

        // 第二页只有这一个输入框（预览卡里没有），所以按「有没有 SetText 动作」找是唯一的。
        compose.onNode(hasSetTextAction()).performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput(称呼)
        compose.onNodeWithText(FontSize.EXTRA.label).performScrollTo().performClick()

        tapPinned(OnboardVoice.nextStep)
        compose.waitUntil(TIMEOUT_MILLIS) { count(OnboardVoice.page3Title) > 0 }
        assertTrue("第三页该有同意那一条", count(OnboardVoice.accept) > 0)
        assertTrue("第三页该有先不用那一条", count(OnboardVoice.decline) > 0)

        tapPinned(OnboardVoice.accept)

        // 首页第一个入口出现 = 引导真的走完了。在此之前只等 idle 不管用：
        // 首页状态来自 Room 与 DataStore，那两条线不归 Compose 的 idling 管。
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.talkAction) > 0 }

        val 落盘 = 等真设置("首页都出来了，引导那四笔却还没落进真偏好") { it.onboardingDone }
        assertEquals("称呼没落进真偏好", 称呼, 落盘.address)
        assertEquals("字号没落进真偏好", FontSize.EXTRA, 落盘.fontSize)
        assertTrue("点了「同意」却没把作息采集打开", 落盘.collectRhythm)
    }

    // ---- 第三例：从真入口按用户的路走完核心链路四段 ----

    /**
     * 作息感知（首页）→ 意愿发现 / 兴趣陪伴（说两句）→ 脑力互动（玩一会儿）→ 回首页。
     *
     * 四段里每一段都断两句：**这一屏独有的在场**，并且**上一屏独有的已经不在**。
     * 只断"新东西出现了"会漏掉一种情形——两屏叠在一起（导航写错、返回没生效）。
     *
     * 到设置页那一步不能靠「设置」这两个字：首页那条入口的文字就是「设置」，
     * 而设置页表头也是「设置」，两处各一个，数出来分不清在哪一屏。改用两张独有文案一起断。
     */
    @Test
    fun 从真入口按用户的路走完核心链路四段() {
        走完引导("老李")

        assertTrue("首页该有说话那个入口", count(HomeVoice.talkAction) > 0)
        assertTrue("首页该有玩一会儿那个入口", count(HomeVoice.playAction) > 0)
        assertTrue("首页该有设置那条", count(HomeVoice.settingsAction) > 0)

        // 段一 → 段二：意愿发现 / 兴趣陪伴
        tap(HomeVoice.talkAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(TalkVoice.pageTitle) > 0 }
        assertEquals("说话页上不该还留着首页那句", 0, count(HomeVoice.sectionTalk))

        tapBack()
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionTalk) > 0 }
        assertEquals("退回首页之后不该还留着说话页的表头", 0, count(TalkVoice.pageTitle))

        // 段二 → 段三：脑力互动
        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        assertEquals("游戏页上不该还留着首页那句", 0, count(HomeVoice.sectionPlay))

        tapBack()
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("退回首页之后不该还留着挑游戏那句", 0, count(PlayVoice.chooseTitle))

        // 段三 → 段四：设置页（`AppRoot` 之外唯一能改这几样的地方）
        tap(HomeVoice.settingsAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(SettingsVoice.saveAddress) > 0 }
        assertEquals("到了设置页，首页那句独有文案就该消失", 0, count(HomeVoice.sectionSettings))
        assertTrue("设置页该有「关于常伴」那一栏", count(SettingsVoice.aboutSection) > 0)
        assertTrue("设置页该有「重新来一遍」那一栏", count(SettingsVoice.resetSection) > 0)

        tapBack()
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionSettings) > 0 }
        assertEquals("退回首页之后不该还留着设置页的行头", 0, count(SettingsVoice.saveAddress))
    }

    // ---- 第四例：从真入口真玩完一局「找一个不一样的」 ----

    /**
     * 六个游戏里的第六个，第一次有一条**从真入口走过去**的用例。
     *
     * 上面那条「走完核心链路四段」只证明了几屏之间**在不在**；它从来没真玩过一局，
     * 也没真说过一句话。而「找一个不一样的」在此之前连一条设备级用例都没有：
     * `app/src/androidTest` 下没有一处提到它，它只在 `app/src/test` 的 `OddOneTest`、
     * `PlayCatalogTest` 与几条守卫测试里出现。这一条补的正是这个缺口——从真 `MainActivity`、
     * 真 `ElderApp` 容器、真导航进去，真点十二格，真走到结束卡。
     *
     * ## 判据为什么不用带种子
     *
     * 这一局是**当场洗牌**出来的（`OddOne.deal` 走 `AppClock` 那一路的随机源），
     * 用例拿不到那两格的下标，也要求不了复现同一局。好在盘面本身能读出答案：十二格里
     * 十格写同一个字、两格写另一个字，而词表 `CardWords.all` 的二十个词**两两之间没有一个是
     * 另一个的子串**，所以在整屏上按**整串相等**数每个词出现几次，出现 `OddOne.ODD_COUNT` 次的
     * 就是「不一样」那个，出现 `CELLS - ODD_COUNT` 次的就是「大多数」那个。
     * 用 `single` 而不是 `first`：顺带把「恰好只有一个词出现两次」也钉住了。
     *
     * ## 这条判据的边界（别当成通用解法）
     *
     * 「按字出现几次认盘面」只对**盘面文字互不相同**的局成立，理由正好是这一局的结构
     * ——一个多数词加一个少数词。换成会有重复文字的局就不成立：记一记的牌背朝上时
     * `faceOf` 给的不是 `cells` 里的字，按屏幕上的字根本认不出牌；舒尔特虽然字也不重复，
     * 但它是靠顺序认的，这条判据对它没有意义。
     *
     * 第 160 轮的第七例把这条边界往里推了一格：「找出一样的」的盘面**是有重复字的**，
     * 但重复得恰好——一对字各出现两次、其余十四个各出现一次（`FindPair.deal` 保证），
     * 所以「整串数一遍、`single` 取出现两次的那个」照样认得出那一对，并且整屏恰好
     * `SIDE * SIDE - 2` 个词各只出现一次，也能逐个钉住。真正的边界因此收窄成两句：
     * `faceOf` 不给真字的局（记一记的牌背）、靠先后认的局（舒尔特、倒着点、单双数）。
     *
     * ## 这一个类到这一轮为止覆盖了八个游戏里的八个
     *
     * 本类的四、五、六、七、八、九、十、十一例依次真玩了「找一个不一样的」「单双数」「倒着点」
     * 「找出一样的」「舒尔特方格」「算一算」「记一记」「找同类」。八个游戏到这一轮为止
     * **每一个都从真入口真玩通了一局**，不再有只剩注入容器下证据的游戏。
     * 这几条不假装一次补上：每从真入口真玩通一个，缺口就少一个，这一轮补的是最后一个。
     *
     * 第 161 轮的第八例补的是舒尔特方格：它与「单双数」「倒着点」共用同一个 `OrderRound` 实现，
     * 差别只在 `order` 的来源（这一局恒是 1 到 25 的升序），所以它顺带证明「按字找格子」这条判据
     * 对同一个实现下的第三份次序也成立。
     *
     * 第 162 轮的第九例补的是算一算：它是这一层第一份**格子里写数字**的局，也是第一份
     * **结构上就没有计时**（`SubtractRound` 没有任何时间字段）却要真点完五道题的局。
     * 它的提示只剩一条：点错只给「不是这个」，`NOT_YET` 与 `ALREADY_DONE` 两句话在本局里
     * 根本不会出现——这两条也写成断言，不是注释。
     *
     * 第 163 轮的第十例补的是记一记，它把「按字找格子」这条判据的边界又往里推了一格：
     * 这一局在盖着的时候**牌面不给真字**（`faceOf` 返回 `Memory.BACK`），十二格全是同一句话，
     * 所以「整串数一遍、`single` 取出那一张」在这里失效。这一例改成照 `PlayScreenTest` 里
     * 那条记一记的走法：永远只点「盖着序列的第 0 个」，用「某个卡字在屏幕上出现几次」认牌——
     * 零次是还盖着，一次是翻开了，两次是配上了。配对失败时把两张盖回去、再重翻第一张，
     * 「第 0 个盖着的」在同一局面内始终回到同一张牌，那条走法因此自洽，并且有自检断言钉着。
     *
     * 第 164 轮的第十一例补的是找同类，也就是最后一个缺口。它的难点与前十例都不同：
     * 这一局的种子是 `deal` 当场抽的，测试拿不到，**要「找哪一类」只能从屏幕上读**。
     * 好在 `PlayVoice.headline` 把类名与个数都写进了头一句（「把「水果」都点出来，一共 4 个」），
     * 于是按 `KindWords.kinds` 逐个用子串匹配去认，认出那一类之后要点的格子就是它 `words.take(4)`——
     * 屏幕上给的那句话与盘上真能点掉的格子因此被钉在一起：点满那四个就出结束卡，点错、多点都不出。
     * 这一例还顺手钉住这局刻意不用的两句提示：`NOT_THIS_ONE` 在点错时出现，`ALREADY_DONE`
     * 在重复点同一格时出现，而 `PICKED` 这一档 `markOf` 从不下发（点过的格子只是被压暗，字还在）。
     *
     * `docs/03`、`docs/06`、`docs/07` 与 `records` 里第 158 / 159 轮写下的「三个」「另外五个游戏」
     * 是历史快照，按 ADR-070「历史快照不回改」留在原处，这一段的覆盖数与本句以第 164 轮为准。
     */
    @Test
    fun 从真入口真玩完一局找一个不一样的() {
        走完引导("老张")

        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        tap(OddOne.game.name)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.startLabel) > 0 }
        tap(PlayVoice.startLabel)

        compose.waitUntil(TIMEOUT_MILLIS) { count(开局头一句) > 0 }
        assertEquals("开局该说这一局要做什么", 1, count(开局头一句))

        // 盘面按「每个字出现几次」认。词表两两无子串关系，所以整串数一遍就够了。
        val 不一样 = CardWords.all.single { count(it) == OddOne.ODD_COUNT }
        val 大多数 = CardWords.all.single { count(it) == OddOne.CELLS - OddOne.ODD_COUNT }
        assertEquals("这一局该有两格跟别人不一样", OddOne.ODD_COUNT, count(不一样))
        assertEquals("其余各格该写着同一个字", OddOne.CELLS - OddOne.ODD_COUNT, count(大多数))

        // 先点一个「大多数」：只回一句话，一局没完，盘面一动没动。
        tapCell(大多数, 0)
        assertEquals("点错了只说这一句", 1, count(PlayHint.NOT_THIS_ONE.text))
        assertEquals("点错不该把这一局了掉", 0, countContaining(结束语))

        // 点出一个不一样的：上句话就该清掉。
        tapCell(不一样, 0)
        assertEquals("点对了那句话就该清掉", 0, count(PlayHint.NOT_THIS_ONE.text))

        // 再点同一格：这一格已经了了，给的是另一句话。
        tapCell(不一样, 0)
        assertEquals("点已经点过的那一格", 1, count(PlayHint.ALREADY_DONE.text))

        // 点出第二个不一样的：这一局完了。
        tapCell(不一样, 1)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.leaveLabel) > 0 }

        assertEquals("结束卡该说刚才真发生的事", 1, countContaining(结束语))
        assertEquals("结束卡该说这一局只留在屏幕上", 1, countContaining("这一局只在屏幕上，关掉就没了。"))
        assertEquals("这一局没在计时，就不该报用时", 0, countContaining("这一局用了"))

        for (word in 不催人的字眼) assertEquals("结束卡上出现了「$word」", 0, countContaining(word))
        assertEquals(1, count(PlayVoice.leaveLabel))
        assertEquals(0, count(PlayVoice.startLabel))
        assertEquals("这一页不留任何能放成绩的东西", 0, scoreLikeTables())

        tap(PlayVoice.leaveLabel)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("点了退路之后该回到首页", 1, count(HomeVoice.talkAction))
        assertEquals("回到首页就不该还留着结束卡", 0, count(PlayVoice.leaveLabel))
    }

    // ---- 第五例：从真入口真玩完一局「单双数」（第 159 轮加） ----

    /**
     * 单双数是**顺序点**的局：先单数升序、再双数升序，一共 25 步。
     *
     * 它比前四例多走一段长路（25 次点击），顺带把「点过之后字还留在格子上」这条界面性质
     * 也钉住了：每一步都得在一片已经点过的格子里按字找到下一个，字要是被抹掉就找不到。
     */
    @Test
    fun 从真入口真玩完一局单双数() {
        走完引导("老陈")

        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        tap(OddEvenGrid.game.name)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.startLabel) > 0 }
        tap(PlayVoice.startLabel)

        // 开局头一句就是这一局的第一个数：单数从 1 起。
        compose.waitUntil(TIMEOUT_MILLIS) { count(单双数头一句) > 0 }
        assertEquals("开局该说这一局第一个该点的数", 1, count(单双数头一句))

        // 25 个数各摆一格：按整串相等数，每个数只该出现一次。
        for (n in 单双数局面.order) assertEquals("盘面上「$n」该只有一格", 1, count(n))

        // 先点一个还轮不到的：只回一句话，一局没完。
        tapCell(单双数局面.order[1], 0)
        assertEquals("点错了只说这一句", 1, count(PlayHint.NOT_YET.text))
        assertEquals("点错不该把这一局了掉", 0, countContaining(单双数结束语前半))

        // 点第一个该点的：那句话清掉，并且直接问到下一个。
        tapCell(单双数局面.order[0], 0)
        assertEquals("点对了那句话就该清掉", 0, count(PlayHint.NOT_YET.text))
        assertEquals("点对之后该问下一个", 1, count(单双数第二句))

        // 剩下的按先后点完，然后该出结束卡。
        for (n in 单双数局面.order.drop(1)) tapCell(n, 0)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.leaveLabel) > 0 }

        assertEquals("结束卡该说刚才真发生的事", 1, countContaining(单双数结束语前半))
        assertEquals("顺序点完的局该说用时只留在这里", 1, countContaining(PlayVoice.doneNote(单双数局面)))
        // 秒数是真计时出来的，整句断不了，所以断「这一局用了」这几个字（与第四例同一个口径）。
        assertEquals("顺序点完的局该报用时", 1, countContaining("这一局用了"))

        for (word in 不催人的字眼) assertEquals("结束卡上出现了「$word」", 0, countContaining(word))
        assertEquals(1, count(PlayVoice.leaveLabel))
        assertEquals(0, count(PlayVoice.startLabel))
        assertEquals("这一页不留任何能放成绩的东西", 0, scoreLikeTables())

        tap(PlayVoice.leaveLabel)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("点了退路之后该回到首页", 1, count(HomeVoice.talkAction))
        assertEquals("回到首页就不该还留着结束卡", 0, count(PlayVoice.leaveLabel))
    }

    // ---- 第六例：从真入口真玩完一局「倒着点」（第 159 轮加） ----

    /**
     * 倒着点也是顺序点的局，只是次序反过来：25、24、23……挨个点一遍，一共 25 步。
     *
     * 它跟单双数共用一条判据（按字找格子），差别在头一句问的是 25 而不是 1——
     * 两例一起，才说明「按字找格子」对次序来源不同的局都成立，不是只对升序那一局成立。
     */
    @Test
    fun 从真入口真玩完一局倒着点() {
        走完引导("老周")

        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        tap(ReverseGrid.game.name)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.startLabel) > 0 }
        tap(PlayVoice.startLabel)

        // 开局头一句是最大的那个数：这一局从大往小点。
        compose.waitUntil(TIMEOUT_MILLIS) { count(倒着点头一句) > 0 }
        assertEquals("开局该说这一局第一个该点的数", 1, count(倒着点头一句))

        for (n in 倒着点局面.order) assertEquals("盘面上「$n」该只有一格", 1, count(n))

        // 先点一个还轮不到的（排在第二位那个）：只回一句话，一局没完。
        tapCell(倒着点局面.order[1], 0)
        assertEquals("点错了只说这一句", 1, count(PlayHint.NOT_YET.text))
        assertEquals("点错不该把这一局了掉", 0, countContaining(倒着点结束语前半))

        tapCell(倒着点局面.order[0], 0)
        assertEquals("点对了那句话就该清掉", 0, count(PlayHint.NOT_YET.text))
        assertEquals("点对之后该问下一个", 1, count(倒着点第二句))

        for (n in 倒着点局面.order.drop(1)) tapCell(n, 0)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.leaveLabel) > 0 }

        assertEquals("结束卡该说刚才真发生的事", 1, countContaining(倒着点结束语前半))
        assertEquals("顺序点完的局该说用时只留在这里", 1, countContaining(PlayVoice.doneNote(倒着点局面)))
        assertEquals("顺序点完的局该报用时", 1, countContaining("这一局用了"))

        for (word in 不催人的字眼) assertEquals("结束卡上出现了「$word」", 0, countContaining(word))
        assertEquals(1, count(PlayVoice.leaveLabel))
        assertEquals(0, count(PlayVoice.startLabel))
        assertEquals("这一页不留任何能放成绩的东西", 0, scoreLikeTables())

        tap(PlayVoice.leaveLabel)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("点了退路之后该回到首页", 1, count(HomeVoice.talkAction))
        assertEquals("回到首页就不该还留着结束卡", 0, count(PlayVoice.leaveLabel))
    }

    // ---- 第七例：从真入口真玩完一局「找出一样的」（第 160 轮加） ----

    /**
     * 找一样的是这个类里最后一类还没真玩过的规则形状：它既没有先后次序，也没有「现在该点哪个」
     * 的头一句——盘面上没有哪一格是「该点的」，只有一张牌跟另一张一样。
     *
     * 它也是这一层最便宜的一例：一局只要点对两下就完。便宜不换来判据放宽——整屏数每个词
     * 出现几次，恰好一个词出现两次就是那一对（`single` 顺带钉住「恰好一个」），
     * 其余十四个词各出现一次，也逐个断一遍。
     */
    @Test
    fun 从真入口真玩完一局找出一样的() {
        走完引导("老吴")

        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        tap(FindPair.game.name)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.startLabel) > 0 }
        tap(PlayVoice.startLabel)

        compose.waitUntil(TIMEOUT_MILLIS) { count(找一样头一句) > 0 }
        assertEquals("开局该说这一局要做什么", 1, count(找一样头一句))

        // 盘面按「每个字出现几次」认：恰好一个出现两次，其余十四个各出现一次。
        val 一对 = CardWords.all.single { count(it) == 2 }
        assertEquals(
            "该有十四个字各只出现一次",
            FindPair.SIDE * FindPair.SIDE - 2,
            CardWords.all.count { count(it) == 1 },
        )
        val 结束语 = PlayVoice.doneLine(找一样局面.copy(pairLabel = 一对), 0)
        val 别的 = CardWords.all.first { it != 一对 && count(it) == 1 }

        // 先点一张不是那一对的：只回一句话，一局没完。
        tapCell(别的, 0)
        assertEquals("点错了只说这一句", 1, count(PlayHint.NOT_THIS_ONE.text))
        assertEquals("点错不该把这一局了掉", 0, countContaining(结束语))

        // 点出那一对的第一张：上句话就该清掉，但一局还没完。
        tapCell(一对, 0)
        assertEquals("点对了那句话就该清掉", 0, count(PlayHint.NOT_THIS_ONE.text))
        assertEquals("才一张还不算成对", 0, countContaining(结束语))

        // 再点同一张：这一张已经点过了，给的是另一句话。
        tapCell(一对, 0)
        assertEquals("点已经点过的那一张", 1, count(PlayHint.ALREADY_DONE.text))

        // 点出第二张：这一局完了。
        tapCell(一对, 1)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.leaveLabel) > 0 }

        assertEquals("结束卡该说刚才真发生的事", 1, countContaining(结束语))
        assertEquals("结束卡该说这一局只留在屏幕上", 1, countContaining(PlayVoice.doneNote(找一样局面)))
        assertEquals("这一局根本不在计时，就不该报用时", 0, countContaining("这一局用了"))

        for (word in 不催人的字眼) assertEquals("结束卡上出现了「$word」", 0, countContaining(word))
        assertEquals(1, count(PlayVoice.leaveLabel))
        assertEquals(0, count(PlayVoice.startLabel))
        assertEquals("这一页不留任何能放成绩的东西", 0, scoreLikeTables())

        tap(PlayVoice.leaveLabel)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("点了退路之后该回到首页", 1, count(HomeVoice.talkAction))
        assertEquals("回到首页就不该还留着结束卡", 0, count(PlayVoice.leaveLabel))
    }

    // ---- 第八例：从真入口真玩完一局「舒尔特方格」（第 161 轮加） ----

    /**
     * 舒尔特方格是第三份「按先后顺序点」的局：1 到 25 挨着点一遍，一共 25 步。
     *
     * 它跟「单双数」「倒着点」共用同一套 `OrderRound` 实现（`tap` 里那三条分支是同一份代码），
     * 差别只在 `order` 是怎么来的：单双数是先单后双、倒着点是从 25 往小，这一局恒是 1 到 25 升序。
     * 三例一起，才说明「按字找格子」这条判据对同一个实现下的三份次序都成立，
     * 而不是只对其中某一局恰好成立。
     *
     * 它也比上面两例多钉一格：这一例真点了一次**已经点过的那一格**，看它给的是
     * 「这个已经点过了」而不是「还在后面，不急」——`tap` 里那两条分支的区别只有这样才看得见。
     */
    @Test
    fun 从真入口真玩完一局舒尔特方格() {
        走完引导("老孙")

        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        tap(SchulteGrid.game.name)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.startLabel) > 0 }
        tap(PlayVoice.startLabel)

        // 开局头一句就是这一局的第一个数：舒尔特从 1 起。
        compose.waitUntil(TIMEOUT_MILLIS) { count(舒尔特头一句) > 0 }
        assertEquals("开局该说这一局第一个该点的数", 1, count(舒尔特头一句))

        // 25 个数各摆一格：按整串相等数，每个数只该出现一次。
        for (n in 舒尔特局面.order) assertEquals("盘面上「$n」该只有一格", 1, count(n))

        // 先点一个还轮不到的（排在第二位那个）：只回一句话，一局没完。
        tapCell(舒尔特局面.order[1], 0)
        assertEquals("点错了只说这一句", 1, count(PlayHint.NOT_YET.text))
        assertEquals("点错不该把这一局了掉", 0, countContaining(舒尔特结束语前半))

        // 点第一个该点的：那句话清掉，并且直接问到下一个。
        tapCell(舒尔特局面.order[0], 0)
        assertEquals("点对了那句话就该清掉", 0, count(PlayHint.NOT_YET.text))
        assertEquals("点对之后该问下一个", 1, count(舒尔特第二句))

        // 再点一次刚点过的那一格：它已经了了，给的不是上面那句话。
        tapCell(舒尔特局面.order[0], 0)
        assertEquals("点已经点过的那一格", 1, count(PlayHint.ALREADY_DONE.text))
        assertEquals("点过的格子不该被当成「还在后面」", 0, count(PlayHint.NOT_YET.text))

        // 剩下的按先后点完，然后该出结束卡。
        for (n in 舒尔特局面.order.drop(1)) tapCell(n, 0)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.leaveLabel) > 0 }

        assertEquals("结束卡该说刚才真发生的事", 1, countContaining(舒尔特结束语前半))
        assertEquals("顺序点完的局该说用时只留在这里", 1, countContaining(PlayVoice.doneNote(舒尔特局面)))
        // 秒数是真计时出来的，整句断不了，所以断「这一局用了」这几个字（与第五、六例同一个口径）。
        assertEquals("顺序点完的局该报用时", 1, countContaining("这一局用了"))

        for (word in 不催人的字眼) assertEquals("结束卡上出现了「$word」", 0, countContaining(word))
        assertEquals(1, count(PlayVoice.leaveLabel))
        assertEquals(0, count(PlayVoice.startLabel))
        assertEquals("这一页不留任何能放成绩的东西", 0, scoreLikeTables())

        tap(PlayVoice.leaveLabel)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("点了退路之后该回到首页", 1, count(HomeVoice.talkAction))
        assertEquals("回到首页就不该还留着结束卡", 0, count(PlayVoice.leaveLabel))
    }

    // ---- 第九例：从真入口真玩完一局「算一算」（第 162 轮加） ----

    /**
     * 算一算的规则形状与上面几例都不同：盘面上三格是数，题面也是数（「100 减 7 是多少？」），
     * 正确答案是题目自己算出来的（`current - deduction`），不是从一张字表里挑一个。
     *
     * 认格子的办法也跟着变：这一局三个数每次都是随机抽出来的（真入口那一局用的是
     * `Random.Default`），所以照抄某一次 `deal` 的 `choices` 会认错格子。这里用的是
     * 「所有可能出现在盘上的数」那张候选表（见 `算一算可能出现的数`），拿去屏幕上挨个数
     * 出现几次——真摆出来的正好三个，再按题面自己给的答案去点。
     *
     * 这一步是这一层一个真教训换来的：第 162 轮第一次跑时就是照抄了种子那一局的 `choices`，
     * 屏幕上报「盘面上「94」该只有一格 expected:<1> but was:<0>`——种子那一局抽到的两个
     * 偏移跟真入口那一局抽到的不是同一对。
     *
     * 这一局还是这一层第一份**结构上就没有计时**的局：`SubtractRound` 里没有任何放时间的字段，
     * 所以结束卡只说算出几道，不许报用时（AC-16.3：结束时**不报用时**、也不给「再来一局」）。
     * 顺带钉住另一件结构上的事：本局只有「不是这个」一种提示，`NOT_YET` 与 `ALREADY_DONE`
     * 那两句话在这里根本不会出现——两条都写成断言。
     */
    @Test
    fun 从真入口真玩完一局算一算() {
        走完引导("老赵")

        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        tap(SubtractSeven.game.name)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.startLabel) > 0 }
        tap(PlayVoice.startLabel)

        // 开局头一句就是第一道算式。
        compose.waitUntil(TIMEOUT_MILLIS) { count(算一算头一句) > 0 }
        assertEquals("开局该问这一道减法", 1, count(算一算头一句))

        val 第一题 = 算一算局面.questions[0]
        val 第一题答案 = 第一题.current - 算一算局面.deduction

        // 盘面上那三个数按屏幕真实存在的认：候选表里数出来正好三个，其中一个必须是答案。
        val 盘面上的数 = 算一算可能出现的数.filter { count(it.toString()) == 1 }
        assertEquals("盘面上该正好三个数", 3, 盘面上的数.size)
        assertTrue("答案该摆在盘面上", 盘面上的数.contains(第一题答案))

        // 先点一个不是答案的：只回一句话，题面不动，一局没完。
        val 错的那个 = 盘面上的数.first { it != 第一题答案 }
        tapCell(错的那个.toString(), 0)
        assertEquals("点错了只说这一句", 1, count(PlayHint.NOT_THIS_ONE.text))
        assertEquals("点错不该把这一局了掉", 0, countContaining("道都算好了"))
        assertEquals("点错不该换下一道", 1, count(算一算头一句))
        assertEquals("这一局没有「还在后面，不急」这种话", 0, count(PlayHint.NOT_YET.text))
        assertEquals("这一局没有「这个已经点过了」这种话", 0, count(PlayHint.ALREADY_DONE.text))

        // 点对的：那句话清掉，并且直接问下一道。
        tapCell(第一题答案.toString(), 0)
        assertEquals("点对了那句话就该清掉", 0, count(PlayHint.NOT_THIS_ONE.text))
        assertEquals("点对之后该问下一道", 1, count(算一算第二句))

        // 剩下的四道按题目自己给的答案挨着点完，然后该出结束卡。
        for (q in 算一算局面.questions.drop(1)) tapCell((q.current - 算一算局面.deduction).toString(), 0)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.leaveLabel) > 0 }

        assertEquals("结束卡该说刚才真算出几道", 1, count(算一算结束语))
        assertEquals("结束卡该说这一局只留在屏幕上", 1, countContaining(PlayVoice.doneNote(算一算局面)))
        // 这一局结构上就没有计时，结束卡不许报用时（与第四、七例同一个口径）。
        assertEquals("这一局根本不在计时，就不该报用时", 0, countContaining("这一局用了"))

        for (word in 不催人的字眼) assertEquals("结束卡上出现了「$word」", 0, countContaining(word))
        assertEquals(1, count(PlayVoice.leaveLabel))
        assertEquals(0, count(PlayVoice.startLabel))
        assertEquals("这一页不留任何能放成绩的东西", 0, scoreLikeTables())

        tap(PlayVoice.leaveLabel)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("点了退路之后该回到首页", 1, count(HomeVoice.talkAction))
        assertEquals("回到首页就不该还留着结束卡", 0, count(PlayVoice.leaveLabel))
    }

    // ---- 第十例：从真入口真玩完一局「记一记」（第 163 轮加） ----

    /**
     * 记一记是这一层第一份**牌背不给真字**的局：盖着的十二格写的都是 `Memory.BACK`（「盖着」），
     * 所以上面几例通用的「按字找格子」在这里失效——同一个字在盘上出现十二次，`single` 挑不出哪一张。
     *
     * 这一例照 `PlayScreenTest` 里那条记一记的走法：永远只点「盖着序列的第 0 个」，用「某个卡字
     * 在屏幕上出现几次」认牌。零次是还盖着，一次是翻开了，两次是配上了。
     *
     * 为什么「第 0 个盖着的」总能回到同一张牌：盖着的那些格子在语义树里的先后就是牌阵的行主序，
     * 而每次「翻一张→配错→盖回去」之后，盖着的集合回到与这一次翻之前**完全相同**的样子，
     * 于是同一个下标又指向同一格。这条走法因此自洽，不需要另造一张「位子→格子」的映射表
     * （第 162 轮跑那条算一算时，正是照抄种子局面的 `choices` 认格子认错了——教训与这条同源）。
     *
     * 最后一对是唯一看不到「两张同框」的一对：配上的同一刻这一局就收了、盘面下屏，所以判据
     * 换成「盘上再没有盖着的牌」（`PlayScreenTest` 里也把这个坑逐字写在 KDoc 里）。
     *
     * `ALREADY_DONE` 那句提示是这一例相对注入容器那条走法的增量：翻开第一张之后再点它一次，
     * 牌**不该**盖回去，只该说那句「已经点过了」。领域层那一支写在 `Memory.tap` 里
     * （`open.index == index -> copy(hint = PlayHint.ALREADY_DONE)`），注入容器那条没有钉过它。
     *
     * 这一局没有计时、也没有成绩（`MemoryRound` 里没有任何放时间或分数的字段），结束卡只说
     * 几句配上了，不许报用时、也不许冒催人字眼（AC-16.3 那一组口径）。
     *
     * ⚠️ 那条「这一轮一次都没翻错」的自检有 **1/10395** 的余量：六对里每对的第一张都正好是
     * 搭档的局真的存在，那一局这条会红。`PlayScreenTest` 里那条记一记的用例登记的是同一件事，
     * 不是新缺口。
     */
    @Test
    fun 从真入口真玩完一局记一记() {
        走完引导("老王")

        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        tap(Memory.game.name)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.startLabel) > 0 }
        tap(PlayVoice.startLabel)

        // 一进来：头一句在，十二张牌一张字都没露。
        compose.waitUntil(TIMEOUT_MILLIS) { count(记一记头一句) > 0 }
        assertEquals("开局该说这一局要做什么", 1, count(记一记头一句))
        assertEquals("开局该有十二张盖着的牌", Memory.PAIRS * 2, count(Memory.BACK))
        for (word in CardWords.all) assertEquals("开局就把「$word」露出来了", 0, count(word))

        val 配上的 = mutableListOf<String>()
        var 翻错几次 = 0
        repeat(Memory.PAIRS) {
            tapCell(Memory.BACK, 0)
            val word = CardWords.all.filterNot { it in 配上的 }.single { count(it) > 0 }

            // 再点一次刚翻开的那一张：牌不该盖回去，只该说那句「已经点过了」。
            tapFace(word)
            assertEquals("再点一次翻开的牌该只说这一句", 1, count(PlayHint.ALREADY_DONE.text))
            assertEquals("点的是同一张牌，它不该盖回去", 1, count(word))

            var 试到第几个 = 0
            while (true) {
                tapCell(Memory.BACK, 试到第几个)
                if (count(word) == 2) break

                // 最后一对配上的同一刻盘面就下屏了，「两张同框」在屏幕上根本观察不到。
                // 不假装看见了它，改成正面确认「盘面已经没了」。
                if (配上的.size == Memory.PAIRS - 1) {
                    assertEquals("最后一对配上了，盘面却没下屏", 0, count(Memory.BACK))
                    break
                }

                // 不是一对：只回一句话，两张都还露着。
                assertEquals("配错了该说这一句", 1, count(PlayHint.MISSED_PAIR.text))
                assertEquals("配错了那一对不该收起来", 1, count(word))

                // 点一下盖回去：两张一起回到牌背，那句话也收走。
                tapCell(Memory.BACK, 0)
                assertEquals("盖回去了那句话还在", 0, count(PlayHint.MISSED_PAIR.text))
                assertEquals("盖回去了牌面还露着", 0, count(word))

                // 重翻第一张，接着试下一格。
                tapCell(Memory.BACK, 0)
                assertEquals("重翻之后第一张没露出来", 1, count(word))
                试到第几个++
                翻错几次++
            }
            配上的 += word
        }
        assertEquals("这一轮一次都没翻错，那句提示根本没被验到", true, 翻错几次 >= 1)

        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.leaveLabel) > 0 }
        assertEquals("结束卡该说六对都配上了", 1, countContaining("6 对都配上了"))
        assertEquals("结束卡该说这一局只留在屏幕上", 1, countContaining(PlayVoice.doneNote(记一记局面)))
        assertEquals("这一局根本不在计时，就不该报用时", 0, countContaining("这一局用了"))

        for (word in 不催人的字眼) assertEquals("结束卡上出现了「$word」", 0, countContaining(word))
        assertEquals(1, count(PlayVoice.leaveLabel))
        assertEquals(0, count(PlayVoice.startLabel))
        assertEquals("这一页不留任何能放成绩的东西", 0, scoreLikeTables())

        tap(PlayVoice.leaveLabel)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("点了退路之后该回到首页", 1, count(HomeVoice.talkAction))
        assertEquals("回到首页就不该还留着结束卡", 0, count(PlayVoice.leaveLabel))
    }

    // ---- 第十一例：从真入口真玩完一局「找同类」（第 164 轮加） ----

    /**
     * 找同类是这一层第一条**既不重复字、也不给牌背**的局，但它换了另一种难认：种子拿不到。
     *
     * `SameKind.deal` 抽哪三类由随机数说了算，而屏幕上**一次也不写类名**——头一句只写
     * 「把「水果」都点出来，一共 4 个」。所以这一例不猜种子，改成**从屏幕上认类**：头一句出来
     * 之后，拿 `KindWords.kinds` 里五个类名逐个去屏幕上做子串匹配，认中哪一个，那一个的四词
     * 就是这一局要找的词。这样类名哪怕改了措辞，认类这一条会跟着一起变，不会悄悄失效。
     *
     * 认出来之后点的都是整串词（`KindWords` 里二十个词两两没有子串关系），所以上面几例通用的
     * 「按字找格子」在这里照用；盘上十二个词互不相同，`tapCell(word, 0)` 对首点与重点都成立，
     * 不需要像记一记那样绕开牌背。
     *
     * 这一例相对注入容器那条走法的增量是「点错」与「重复点」两句话都钉住：点一个不属于这一类的
     * 词只回 `NOT_THIS_ONE`、一局不完、目标那几格不动；再点一次点过的格子只回一句「已经点过了」，
     * 格子**不该**从盘上消失，一局也**不该**因此了掉。这两支写在 `SameKind.tap` 里，
     * 注入容器那条都没钉过。
     *
     * `PICKED` 这一局从不下发（`SameKindRound.markOf` 刻意不用它，点过的格子只记在 `found` 里），
     * 所以判据一律用「目标那几格还在不在屏幕上」，不看格子颜色。
     *
     * 这一局没有计时、也没有成绩（`SameKindRound` 里没有任何放时间或分数的字段），结束卡只说
     * 这一类都点出来了，不许报用时、也不许冒催人字眼（AC-16.3 那一组口径）。
     */
    @Test
    fun 从真入口真玩完一局找同类() {
        走完引导("老李")

        tap(HomeVoice.playAction)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.chooseTitle) > 0 }
        tap(SameKind.game.name)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.startLabel) > 0 }
        tap(PlayVoice.startLabel)

        // 头一句把「找哪一类、一共几个」都写出来了。按类名逐个去屏幕上认，不猜种子。
        compose.waitUntil(TIMEOUT_MILLIS) {
            KindWords.kinds.any { countContaining("把「${it.label}」都点出来") > 0 }
        }
        val 目标 = KindWords.kinds.single { countContaining("把「${it.label}」都点出来") > 0 }
        val 参考局面 = 找同类参考局面(目标.label)
        val 要找的词 = 目标.words.take(SameKind.PER_KIND)

        assertEquals("开局该把「找哪一类、一共几个」写成一句话", 1, count(PlayVoice.headline(参考局面)))
        assertEquals("要找的那一类该都在盘上", SameKind.PER_KIND, 要找的词.count { count(it) > 0 })
        assertEquals("盘上该正好三类各四个词", SameKind.KINDS_ON_BOARD * SameKind.PER_KIND, KindWords.all.count { count(it) > 0 })

        // 点一个不属于这一类的：只回一句话，一局没完，目标那几格没受影响。
        val 别的词 = KindWords.all.first { it !in 要找的词 && count(it) > 0 }
        tapCell(别的词, 0)
        assertEquals("点错了只说这一句", 1, count(PlayHint.NOT_THIS_ONE.text))
        assertEquals("点错不该把这一局了掉", 0, count(PlayVoice.doneLine(参考局面, 0)))
        assertEquals("点错了目标那几格不该受影响", SameKind.PER_KIND, 要找的词.count { count(it) > 0 })

        // 点出第一个：上一句话清掉、一局仍没完；再点它一次只说「已经点过了」，仍不完、不消失。
        tapCell(要找的词[0], 0)
        assertEquals("点对了那句话就该清掉", 0, count(PlayHint.NOT_THIS_ONE.text))
        assertEquals("点对一格不该就把这一局了掉", 0, count(PlayVoice.doneLine(参考局面, 0)))
        tapCell(要找的词[0], 0)
        assertEquals("再点一次点过的格子该只说这一句", 1, count(PlayHint.ALREADY_DONE.text))
        assertEquals("再点一次不该把这一局了掉", 0, count(PlayVoice.doneLine(参考局面, 0)))
        assertEquals("点过的格子不该从盘上消失", 1, count(要找的词[0]))

        for (word in 要找的词.drop(1)) tapCell(word, 0)
        compose.waitUntil(TIMEOUT_MILLIS) { count(PlayVoice.leaveLabel) > 0 }
        assertEquals("结束卡该说这一类都点出来了", 1, count(PlayVoice.doneLine(参考局面, 0)))
        assertEquals("结束卡该说这一局只留在屏幕上", 1, countContaining(PlayVoice.doneNote(参考局面)))
        assertEquals("这一局根本不在计时，就不该报用时", 0, countContaining("这一局用了"))

        for (word in 不催人的字眼) assertEquals("结束卡上出现了「$word」", 0, countContaining(word))
        assertEquals(1, count(PlayVoice.leaveLabel))
        assertEquals(0, count(PlayVoice.startLabel))
        assertEquals("这一页不留任何能放成绩的东西", 0, scoreLikeTables())

        tap(PlayVoice.leaveLabel)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.sectionPlay) > 0 }
        assertEquals("点了退路之后该回到首页", 1, count(HomeVoice.talkAction))
        assertEquals("回到首页就不该还留着结束卡", 0, count(PlayVoice.leaveLabel))
    }

    // ---- 走法与读数 ----

    /** 引导第一页（它独有「它现在会做的」那一栏）。首页首帧还在读盘，所以必须等。 */
    private fun 等首屏出现() {
        compose.waitUntil(TIMEOUT_MILLIS) { count(OnboardVoice.doesSection) > 0 }
    }

    /** 自己走完引导三页，停在首页上。十一例都从"刚装好"起步，所以每例各走一遍。 */
    private fun 走完引导(称呼: String) {
        等首屏出现()
        tapPinned(OnboardVoice.nextButton)
        compose.waitUntil(TIMEOUT_MILLIS) { count(OnboardVoice.page2Title) > 0 }
        compose.onNode(hasSetTextAction()).performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput(称呼)
        compose.onNodeWithText(FontSize.EXTRA.label).performScrollTo().performClick()
        tapPinned(OnboardVoice.nextStep)
        compose.waitUntil(TIMEOUT_MILLIS) { count(OnboardVoice.page3Title) > 0 }
        tapPinned(OnboardVoice.accept)
        compose.waitUntil(TIMEOUT_MILLIS) { count(HomeVoice.talkAction) > 0 }
    }

    /** 屏幕上正好有几个节点带这段文字。整串相等，不做子串匹配。 */
    private fun count(text: String): Int =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    /**
     * 屏幕上有几个节点的文字**含有**这一段。用在「这句措辞里嵌着会变的数」的场合。
     *
     * `onNodeWithText(text, substring = true)` 走的是 `substring` 匹配，与 `count` 的整串相等
     * 是两套尺子：结语里那几句带标点的整句，用整串相等去数会一位标点之差就漏。
     */
    private fun countContaining(text: String): Int =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    /**
     * 点一个写在滚动区里的控件。
     *
     * 先等它出现再点，不是可有可无的礼貌（首页第一帧是 `HomeUiState.Loading`，三个入口一个都不在），
     * 之后 `performScrollTo` 把它滚进视线，再点。
     */
    private fun tap(text: String) {
        compose.waitUntil(TIMEOUT_MILLIS) { count(text) > 0 }
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    /**
     * 点盘面上第 [index] 个写着 [text] 的格子。
     *
     * 同一个字在盘上出现好几次，`onNodeWithText` 会因为「不止一个」直接失败，所以按序取。
     * 顺序即下标顺序：`PlayGrid` 按 `cells.chunked(columns)` 行主序铺格子（见 `PlayScreen.kt`）。
     */
    private fun tapCell(text: String, index: Int) {
        compose.waitUntil(TIMEOUT_MILLIS) { count(text) > index }
        compose.onAllNodesWithText(text)[index].performScrollTo().performClick()
    }

    /**
     * 点一张**已经翻开**的牌。`tapCell` 只能按牌背上的字找节点，翻开之后那一格写的是卡字本身，
     * 再拿 [Memory.BACK] 就找不到它了。同一张牌刚翻过一次时只有它那一个节点带这个字，
     * 所以按序取第 [index] 个（第 163 轮的第十例要用）。
     */
    private fun tapFace(text: String, index: Int = 0) {
        compose.waitUntil(TIMEOUT_MILLIS) { count(text) > index }
        compose.onAllNodesWithText(text)[index].performScrollTo().performClick()
    }

    /** 点一个钉在底部的按钮：它不在滚动区里，`performScrollTo` 找不到可滚的祖先，会直接失败。 */
    private fun tapPinned(text: String) {
        compose.waitUntil(TIMEOUT_MILLIS) { count(text) > 0 }
        compose.onNodeWithText(text).assertIsDisplayed().performClick()
    }

    private fun tapBack() {
        compose.onNodeWithContentDescription(CommonVoice.back).performClick()
    }

    /** 读一次**真偏好**。用的是应用自己那份 DataStore，不是临时注入的。 */
    private fun 真设置(): AppSettings = runBlocking { 真容器.settings.settings.first() }

    /**
     * 真库里像"成绩/记录"的表有几张。这一页该是 0。
     *
     * 名字带 play / game / score / record 的算数。这不是"整库没有持久化"的证明，
     * 只说这部分没给成绩留位置——`PlayVoice.doneNote` 那句「这一局只在屏幕上」得有个落点。
     */
    private fun scoreLikeTables(): Int = 真容器.database.query(
        SimpleSQLiteQuery(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND " +
                "(name LIKE '%play%' OR name LIKE '%game%' OR name LIKE '%score%' OR name LIKE '%record%')"
        )
    ).use { it.count }

    /**
     * 等到真偏好满足条件为止，拿最后一次读到的值去断。
     *
     * 界面翻页与四笔写入之间隔着几条协程，硬读一次可能读到上一份快照；
     * 这里给到 [TIMEOUT_MILLIS] 的宽限，超了就把**实际读到的东西**写进失败信息里。
     */
    private fun 等真设置(说明: String, 条件: (AppSettings) -> Boolean): AppSettings {
        val 期限 = System.currentTimeMillis() + TIMEOUT_MILLIS
        var 末次 = 真设置()
        while (!条件(末次) && System.currentTimeMillis() < 期限) {
            Thread.sleep(50)
            末次 = 真设置()
        }
        assertTrue("$说明；实际读到的是 $末次", 条件(末次))
        return 末次
    }

    /**
     * 判据里的文案取自产品自己的函数，不另抄一份字面量——改措辞只需改 `PlayVoice`。
     *
     * `PlayVoice.headline` / `PlayVoice.doneLine` 都只按 `is OddOneRound` 这一支取字，
     * 所以用一份真 `deal` 出的局面取到的句子，与场上那一局逐字相同。
     */
    private val 参考局面 = OddOne.deal(Random(1))
    private val 开局头一句 get() = PlayVoice.headline(参考局面)
    private val 结束语 get() = PlayVoice.doneLine(参考局面, 0)

    /**
     * 另外两局顺序点的局（第 159 轮加）。
     *
     * 取字的路子与上面那一份相同：`PlayVoice.headline` / `doneLine` 只按 `is OrderRound` 取字，
     * 所以拿一份真 `deal` 出的局面取到的句子，与场上那一局逐字相同。
     * 类型显式写成 `OrderRound`，因为下面要用 `copy(step = …)` 拼出"走到第几步"的那句话。
     */
    private val 单双数局面: OrderRound = OddEvenGrid.deal(Random(1))
    private val 倒着点局面: OrderRound = ReverseGrid.deal(Random(1))

    private val 单双数头一句 get() = PlayVoice.headline(单双数局面)
    private val 单双数第二句 get() = PlayVoice.headline(单双数局面.copy(step = 1))
    private val 单双数结束语 get() = PlayVoice.doneLine(单双数局面, 0)

    /** 结束语里不含用时的那半句。「这一局用了 N 秒」的 N 是实数，整句断不了。 */
    private val 单双数结束语前半 get() = 单双数结束语.substringBefore("这一局用了")

    private val 倒着点头一句 get() = PlayVoice.headline(倒着点局面)
    private val 倒着点第二句 get() = PlayVoice.headline(倒着点局面.copy(step = 1))
    private val 倒着点结束语 get() = PlayVoice.doneLine(倒着点局面, 0)
    private val 倒着点结束语前半 get() = 倒着点结束语.substringBefore("这一局用了")

    /** 找一样的（第 160 轮加）。它按规则取字，与上面几份同一个路子。 */
    private val 找一样局面 = FindPair.deal(Random(1))
    private val 找一样头一句 get() = PlayVoice.headline(找一样局面)

    /** 舒尔特方格（第 161 轮加）。它与单双数、倒着点共用同一份 `OrderRound` 实现，取字的路子也相同。 */
    private val 舒尔特局面: OrderRound = SchulteGrid.deal(Random(1))
    private val 舒尔特头一句 get() = PlayVoice.headline(舒尔特局面)
    private val 舒尔特第二句 get() = PlayVoice.headline(舒尔特局面.copy(step = 1))
    private val 舒尔特结束语 get() = PlayVoice.doneLine(舒尔特局面, 0)
    private val 舒尔特结束语前半 get() = 舒尔特结束语.substringBefore("这一局用了")

    /**
     * 算一算（第 162 轮加）。
     *
     * 它与上面几份取字的路子相同（`PlayVoice.headline` / `doneLine` 只按 `is SubtractRound` 取字），
     * 但**不能**像顺序点的局那样拼「结束语前半」：这一局的 `doneLine` 里根本没有「这一局用了」，
     * `substringBefore` 会原样返回整句，那样的断言等于没断。用时那一条按「不许出现」来断。
     */
    private val 算一算局面: SubtractRound = SubtractSeven.deal(Random(1))
    private val 算一算头一句 get() = PlayVoice.headline(算一算局面)
    private val 算一算第二句 get() = PlayVoice.headline(算一算局面.copy(step = 1))
    private val 算一算结束语 get() = PlayVoice.doneLine(算一算局面, 0)

    /**
     * 算一算盘面上**可能**出现的每一个数（第 162 轮加）。
     *
     * 三个选项不是定死的：每道题都从偏移表里随机抽两个干扰项，再连同答案一起打乱，
     * 所以「种子里的那一局」与「真入口那一局」摆出来的三个数不一定一样。把多个种子
     * 摊开取并集，就得到一张与种子无关的候选表——测试拿它去屏幕上认数，既不猜数字，
     * 也不把偏移表抄进测试（偏移表改了，这张表和断言会一起跟着变）。
     */
    private val 算一算可能出现的数: Set<Int> =
        (1..40).flatMap { SubtractSeven.deal(Random(it)).questions }.flatMap { it.choices }.toSet()

    /**
     * 记一记（第 163 轮加）。
     *
     * `PlayVoice.headline` / `doneLine` 只按 `is MemoryRound` 取字，与牌面摆成什么样无关，
     * 所以这里随便给一副局面就够。`deal` 用的是固定种子，同一颗种子出同一局。
     *
     * 但**不拼「结束语前半」**：这一局的 `doneLine` 里没有「这一局用了」，`substringBefore`
     * 会把整句原样返回，那样的断言等于没断。用时那一条按「不许出现」来断（与第九例同一个口径）。
     */
    private val 记一记局面: MemoryRound = Memory.deal(Random(1))

    private val 记一记头一句 get() = PlayVoice.headline(记一记局面)

    /**
     * 找同类（第 164 轮加）。
     *
     * 这一例**不猜种子**，所以不做 `SameKind.deal(Random(1))`：要认的局面是从屏幕上读出来的
     * （头一句里的类名）。这里只按 `PlayVoice` 取字的规矩把那副局面**补出来**——`headline`
     * 与 `doneLine` 只按 `is SameKindRound` 取字，看的是 `kindLabel` 与 `targets.size`，
     * 与盘面摆成什么样无关，所以 `cells` 留空、`targets` 让出四格就够用。
     *
     * 目标类一共几个由 `SameKind.PER_KIND` 说了算，不写死 4：这个数改了，这条断言跟着改。
     */
    private fun 找同类参考局面(类名: String): SameKindRound = SameKindRound(
        gameId = SameKind.ID,
        cells = emptyList(),
        kindLabel = 类名,
        targets = (0 until SameKind.PER_KIND).toSet(),
    )

    /** 结束卡上不许出现的催人字眼。与 `PlayScreenTest` 那份同源，但两个类取不到彼此。 */
    private val 不催人的字眼 =
        listOf("再来", "继续玩", "下一局", "再玩", "倒计时", "还剩", "加油", "坚持")

    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
    }
}

/**
 * 让真存储从"刚装好"起步，并在用例之后把它抹回去。
 *
 * 用的是**产品自己的** `AllDataEraser`——设置页「清空全部数据」走的也是它。
 * 抹完还要核一次 `onboardingDone`：抹不动就当场红，不把"起点没摆正"留到用例里去当谜案。
 *
 * 收尾那句为什么不能简单塞进 `finally`：用例本身已经抛了异常时，`finally` 里再抛会把原来那条
 * 顶掉，现场就只剩"收尾失败"。这里改成把收尾的异常挂到原来那条上（`addSuppressed`）。
 */
private class 真存储从零起步(private val 取容器: () -> AppContainer) : TestRule {

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            runBlocking { 取容器().allDataEraser.erase() }
            assertTrue(
                "起点没摆正：真偏好里 onboardingDone 已经是 true，本类要求从「刚装好」起步",
                !runBlocking { 取容器().settings.settings.first() }.onboardingDone,
            )

            try {
                base.evaluate()
            } catch (用例失败: Throwable) {
                try {
                    抹干净()
                } catch (收尾失败: Throwable) {
                    用例失败.addSuppressed(收尾失败)
                }
                throw 用例失败
            }
            抹干净()
        }

        private fun 抹干净() {
            runBlocking { 取容器().allDataEraser.erase() }
            assertTrue(
                "收尾没擦干净：真偏好里 onboardingDone 还是 true",
                !runBlocking { 取容器().settings.settings.first() }.onboardingDone,
            )
        }
    }
}
