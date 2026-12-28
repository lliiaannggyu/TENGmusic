package com.tengwear.tengmusic.ui

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.Text
import androidx.compose.foundation.Image
import com.tengwear.tengmusic.Album
import com.tengwear.tengmusic.PlayerViewModel
import com.tengwear.tengmusic.coverflow.CoverCache
import com.tengwear.tengmusic.coverflow.CoverFlow
import com.tengwear.tengmusic.coverflow.CoverFlowParams
import com.tengwear.tengmusic.coverflow.CoverFlowState
import com.tengwear.tengmusic.coverflow.rememberCoverFlowState
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 专辑选曲页（iPod Classic「Cover Flow」，v1.47 起按专辑浏览）：
 * 一张封面 = 一张专辑（不再按单曲平铺）。
 *
 * 交互：
 *  - 表冠旋转 → 每咔哒一格翻一张专辑
 *  - 轻触侧面封面 → 滚到正中；轻触已居中的封面 → 打开该专辑的歌曲列表
 *  - 上滑居中的专辑 → 卡片跟手向上翻转、放大、模糊成背景 → 播放器UI模糊出现 → 播放该专辑全部歌曲
 *  - 下滑屏幕 → 返回播放页
 *  - 打开动画：先定位到当前播放的专辑，两侧专辑从内向外依次展开（线性）
 *
 * 表冠焦点：项目统一 rememberRotaryFocusRequester(active)（详见历史注释）。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun AlbumCoverFlow(
    vm: PlayerViewModel,
    modifier: Modifier = Modifier,
    sizeFraction: Float = 0.5f,
    onBack: () -> Unit = {},
    onOpenAlbum: (Album) -> Unit = {},
    onSwipeUpPlay: (Album) -> Unit = {},
    active: Boolean = true,
) {
    val tracks by vm.tracks.collectAsState()
    val albums by vm.albums.collectAsState()
    val index by vm.currentIndex.collectAsState()
    // 专辑流展开动画开关（v1.74，设置页可关；关闭则卡片直接呈现）
    val animEnabled by vm.flowAnimEnabled.collectAsState()
    val context = LocalContext.current

    // ===== 环形专辑流 =====
    // 在真实专辑前后各拼接若干张克隆，第一张左边能看到最后一张、最后一张右边能看到第一张。
    // clone 数量随专辑数自适应；只有 1 张专辑时不克隆。
    val albumCount = albums.size
    // 真正无缝循环：前后各复制 REP 组（不是 1 组）。
    // 缓冲越厚，滑动惯性再大也不会撞到物理头尾的 spacer；一旦中心滑进最外侧那组，
    // 就瞬时平移回中间真实区（内容是同一批专辑、位置完全对齐），用户全程看不到接缝。
    val rep = 3
    val clone = if (albumCount > 1) albumCount * rep else albumCount
    val contentCount = clone + albumCount + clone
    /** content 下标 → 真实专辑下标（统一取模，负数正确回绕） */
    fun realOf(contentIdx: Int): Int {
        if (albumCount <= 0) return 0
        val r = (contentIdx - clone) % albumCount
        return if (r < 0) r + albumCount else r
    }
    // 供 remember state 的点击回调读取最新值（state 只 remember 一次，闭包不能捕获旧值）
    val albumsHolder = remember { mutableStateOf(albums) }
    albumsHolder.value = albums
    val cloneHolder = remember { mutableIntStateOf(clone) }
    cloneHolder.value = clone
    val contentCountHolder = remember { mutableIntStateOf(contentCount) }
    contentCountHolder.value = contentCount

    // 最靠近屏幕中心的「content 下标」（真实专辑 = realOf(content 下标)）
    val centeredIndex = remember { mutableStateOf(clone) }
    val vibrator = remember { context.getSystemService(Vibrator::class.java) }
    val buzzMs by vm.flowBuzzMs.collectAsState()
    val buzzStrength by vm.flowBuzzStrength.collectAsState()
    val buzzMsHolder = remember { mutableIntStateOf(12) }
    buzzMsHolder.value = buzzMs
    val buzzAmpHolder = remember { mutableIntStateOf(255) }
    buzzAmpHolder.value = (255 * buzzStrength / 100).coerceIn(1, 255)
    val buzzSuppressUntil = remember { mutableStateOf(0L) }

    // 定位/回环跳转期间抑制「兜底归位」，否则会把刚定位好的列表又拽回去
    val suppressSnapUntil = remember { mutableStateOf(0L) }

    // ===== 上滑播放整张专辑（v1.80 修正翻转方向与行程）=====
    // 阶段1（跟手）：中心专辑向外翻转（rotationX 正向 0..180°，外翻）；
    // 过阈值松手后先由惯性补完剩余角度直到 180° 翻到背面，再进入阶段2：放大 + 模糊成背景 → 回调 onSwipeUpPlay(album)。
    val swipeUpProgress = remember { mutableFloatStateOf(0f) } // 0..1 翻转进度（对应 0..180°）
    val swipeUpStage2 = remember { mutableFloatStateOf(0f) }   // 0..1 放大+模糊进度
    val swipeUpDragPx = remember { mutableFloatStateOf(0f) }   // 当前向上拖拽像素
    val swipeScope = rememberCoroutineScope()
    val swipeLocked = remember { mutableStateOf(false) }      // 收尾动画期间不再响应手势
    val swipeDragging = remember { mutableStateOf(false) }    // 上滑手势进行中：锁住横向浏览与表冠

    // 首次定位只允许执行一次：此前 LaunchedEffect(active, albums.size) 在
    // 「从专辑详情返回专辑流」时也会重新触发 —— 把用户硬拽回当前播放专辑，
    // 正是「动画乱跳/卡顿」的来源。现在用标记保证一次会话只定位一次
    // （浮层整体关闭时组合销毁、remember 重置，下次打开仍会正常定位）。
    val didInitialPlacement = remember { mutableStateOf(false) }
    // 展开动画状态（v1.74 恢复，受设置开关控制）：
    // 动画进行时按与中心卡片的距离依次渐显+放大；结束后恒为最终状态，
    // 滑动/回环不做透明度变化，避免「一圈有封面一圈黑白 / 闪卡」。
    val animActive = remember { mutableStateOf(false) }
    val animProgress = remember { mutableFloatStateOf(1f) }
    // 展开动画的距离锚点：打开时定位到的 content 下标（固定不随滑动）
    val startContentIdx = remember { mutableIntStateOf(0) }

    var state: CoverFlowState? = null
    state = rememberCoverFlowState(
        onItemClick = { idx ->
            val s = state
            if (s != null && idx == centeredIndex.value) {
                // 点「已居中」的封面 → 打开它对应的真实专辑
                val real = realOf(idx)
                albumsHolder.value.getOrNull(real)?.let(onOpenAlbum)
            } else {
                s?.scrollToItem(idx)
            }
        }
    )

    val focusRequester = rememberRotaryFocusRequester(active)

    val density = LocalDensity.current
    val snapTolerancePx = with(density) { 2.dp.toPx() }

    LaunchedEffect(state) {
        val s = state ?: return@LaunchedEffect
        val listState = s.lazyListState
        var stillFrames = 0
        while (true) {
            val total = contentCountHolder.value
            val cl = cloneHolder.value
            val ac = albumsHolder.value.size
            if (total <= 0 || ac <= 0) { delay(60); continue }
            // 一次 layoutInfo 遍历同时求出中心下标与像素偏移：此前两个函数各自访问
            // layoutInfo（每次访问都分配可见项快照），滑动中每 40ms 多一倍对象分配
            // 加重 GC —— GC 暂停同样会卡音频线程。
            val snap = centeredSnapshot(listState)
            val newContent = if (snap.first < 0) 0 else (snap.first - 1).coerceIn(0, total - 1)
            if (newContent != centeredIndex.value) {
                centeredIndex.value = newContent
                if (System.currentTimeMillis() >= buzzSuppressUntil.value) {
                    buzz(vibrator, buzzMsHolder.value, buzzAmpHolder.value)
                }
            }
            // ===== 真正无缝循环：中心一旦越过「中间真实区」，整表平移整数个周期 =====
            // 中间真实区 content ∈ [cl, cl+ac)；前后各有 cl 张克隆。
            // 当中心滑到真实区左侧相邻那一组 ([cl-ac, cl)) → 平移 +ac；
            // 滑到右侧相邻那一组 ([cl+ac, cl+2ac)) → 平移 -ac。
            // 平移 ac 张后指向的是「同一张专辑的克隆」，画面完全一样，但列表位置重回中间，
            // 于是两侧又各有整组克隆缓冲，物理头尾的 spacer 永远碰不到。
            // 关键：不要求 isScrollInProgress==false —— 滑动中也要回环，否则惯性大时
            // 会先撞到物理边界再回弹，看起来就是「到头了跳回第一张」。
            // 回环触发带：允许中心在「真实区 + 两侧各一组克隆」内自由滑动，
            // 只有当中心滑进更外侧那组（fast approaching 物理头尾）时才瞬时拉回中间。
            // 带两侧各留 ac 张缓冲，滑动惯性再大也碰不到 spacer，手感顺滑不打断。
            val loopLow = cl - ac      // 左侧缓冲带下限
            val loopHigh = cl + 2 * ac // 右侧缓冲带上限
            if (ac > 1 && System.currentTimeMillis() >= suppressSnapUntil.value &&
                (newContent < loopLow || newContent >= loopHigh)
            ) {
                // 平移整数个周期，把当前专辑锚回中间真实区 [cl, cl+ac)。
                // 内容 identical（同一张专辑的克隆），画面无跳变。
                val real = ((newContent - cl) % ac + ac) % ac
                val jumpTo = cl + real
                if (jumpTo in 0 until total && jumpTo != newContent) {
                    suppressSnapUntil.value = System.currentTimeMillis() + 220
                    buzzSuppressUntil.value = System.currentTimeMillis() + 220
                    centeredIndex.value = jumpTo
                    s.snapInstant(jumpTo)
                    stillFrames = 0
                    delay(40)
                    continue
                }
            }
            val offPx = snap.second
            if (!listState.isScrollInProgress && abs(offPx) > snapTolerancePx &&
                System.currentTimeMillis() >= suppressSnapUntil.value
            ) {
                stillFrames++
                // 30ms 轮询 + 3 帧阈值 ≈ 停止后 90ms 内吸附归位；
                // 此前 60ms×8 帧 ≈ 0.5s 才吸附，表冠翻页后要"卡"半秒才回正。
                if (stillFrames >= 2) {
                    s.scrollToItem(centeredIndex.value)
                    stillFrames = 0
                }
            } else {
                stillFrames = 0
            }
            // 低性能设备优化：静止时轮询降到 120ms（原来恒定 30ms，即使不滑动也
            // 每 30ms 遍历 visibleItems 唤醒 CPU，长此以往抢占音频线程）；
            // 滑动中保持 40ms 高频以保证回环/吸附跟手。静止时 offPx 基本为 0，
            // 不需要高频检查，120ms 足够检测表冠的一次翻页并立刻切回高频。
            delay(if (listState.isScrollInProgress) 40L else 120L)
        }
    }

    // 进入专辑流：先定位到「当前正在播放」的专辑（无任何展开动画，直接呈现）
    LaunchedEffect(active, albums.size) {
        if (active) {
            // 每次进入专辑流都把上滑状态复位，避免上次动画残留
            swipeUpProgress.floatValue = 0f
            swipeUpDragPx.floatValue = 0f
            swipeLocked.value = false
        }
        if (!active || albums.isEmpty()) return@LaunchedEffect
        // 从专辑详情返回（active 再次变 true）绝不重新定位，
        // 用户停在哪张专辑就留在哪张 —— 否则就是"返回时突然乱跳"。
        if (didInitialPlacement.value) return@LaunchedEffect
        didInitialPlacement.value = true
        var tries = 0
        while (state?.geometry == null && tries < 100) { delay(16); tries++ }
        // 当前播放曲目所属专辑的真实下标（找不到 → 0）
        val curReal = if (index in 0..tracks.lastIndex) {
            albums.indexOfFirst { index in it.trackIndices }.coerceAtLeast(0)
        } else 0
        // 真实下标 → content 下标（落在中间的真实区，前后都有克隆环绕）
        val curContent = cloneHolder.value + curReal
        centeredIndex.value = curContent
        buzzSuppressUntil.value = System.currentTimeMillis() + 900
        suppressSnapUntil.value = System.currentTimeMillis() + 900
        // 瞬时定位到当前专辑：绝不用动画滚动（否则打开瞬间会看到一串封面飞过＝像加载）
        state?.snapInstant(curContent)
        // 展开动画（v1.74）：设置开关开启时，从中心向两侧依次渐显放大（600ms 线性）；
        // 关闭则直接以最终状态呈现（省性能，低端设备可选）。
        startContentIdx.value = curContent
        if (!animEnabled) {
            animActive.value = false
            animProgress.value = 1f
        } else {
            animActive.value = true
            animProgress.value = 0f
            animate(0f, 1f, animationSpec = tween(durationMillis = 600, easing = LinearEasing)) { value, _ ->
                animProgress.value = value
            }
            animProgress.value = 1f
            animActive.value = false
        }
    }

    // 进入专辑流即后台预解码全部封面进 LruCache：
    // 之后克隆区/回环/快速滑动渲染的永远都是同一张内存位图，无任何异步加载中间态。
    LaunchedEffect(albums) {
        if (albums.isNotEmpty()) CoverCache.preloadAll(context, albums)
    }

    Box(
        modifier = modifier.fillMaxSize().background(Color(0xFF06070A)),
        contentAlignment = Alignment.Center
    ) {
        if (albums.isEmpty()) {
            Text(
                "暂无专辑\n授权后自动扫描本地音乐",
                fontSize = 12.sp,
                color = Color.Gray,
                textAlign = TextAlign.Center
            )
            return@Box
        }

        var dragAcc by remember { mutableFloatStateOf(0f) }

        val listState = state?.lazyListState

        val crownSens by vm.crownSens.collectAsState()
        val crownFling by vm.crownFling.collectAsState()
        val sensHolder = remember { mutableFloatStateOf(1f) }
        sensHolder.value = crownSens
        val flingHolder = remember { mutableFloatStateOf(1f) }
        flingHolder.value = crownFling
        val decay = rememberSplineBasedDecay<Float>()
        val scaledFling = remember(decay) {
            object : FlingBehavior {
                override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                    // 上滑翻卡期间不接受表冠惯性滚动，避免把正在翻转的卡片切走
                    if (swipeDragging.value || swipeLocked.value) return 0f
                    val v0 = initialVelocity * flingHolder.value
                    if (abs(v0) <= 50f) return v0
                    var lastValue = 0f
                    AnimationState(initialValue = 0f, initialVelocity = v0).animateDecay(decay) {
                        val delta = value - lastValue
                        lastValue = value
                        val consumed = scrollBy(delta)
                        if (abs(delta - consumed) > 0.5f) cancelAnimation()
                    }
                    return lastValue
                }
            }
        }
        val scaledListState = listState?.let { ls ->
            rememberScrollableState { delta ->
                // 上滑翻卡期间表冠不驱动列表
                if (swipeDragging.value || swipeLocked.value) 0f
                else ls.dispatchRawDelta(delta * sensHolder.value)
            }
        }
        // 上滑跟手/收尾期间锁住横向浏览（触摸 + 表冠），防止卡片被切走或动画被打断
        val swipeBusy = swipeDragging.value || swipeLocked.value

        Box(
            modifier = Modifier
                .fillMaxSize()
                .let { m ->
                    // 始终挂载 rotaryScrollable（保持 modifier 结构稳定，避免上滑途中节点重建导致手势取消）；
                    // 上滑期间由 scaledListState / scaledFling 的忙门返回 0 来忽略表冠输入。
                    if (scaledListState != null) {
                        m.rotaryScrollable(
                            RotaryScrollableDefaults.behavior(
                                scrollableState = scaledListState,
                                flingBehavior = scaledFling,
                                hapticFeedbackEnabled = false,
                            ),
                            focusRequester,
                        )
                    } else {
                        m
                    }
                }
                .pointerInput(Unit) {
                    val downThreshold = with(density) { 60.dp.toPx() }
                    val upThreshold = with(density) { 72.dp.toPx() }
                    // 手指行程：144dp 走完 180°，阈值 72dp 恰好对应翻到 90°（侧立），
                    // 松手后剩余 90°→180° 由收尾动画补完，翻到背面。
                    val upSpan = with(density) { 144.dp.toPx() }
                    val slop = viewConfiguration.touchSlop

                    // 松手/取消结算：上滑提交翻转 / 下滑返回 / 未过阈值回弹
                    fun settle() {
                        if (swipeLocked.value) return
                        when {
                            dragAcc >= downThreshold -> {
                                dragAcc = 0f
                                swipeDragging.value = false
                                swipeUpDragPx.floatValue = 0f
                                swipeUpProgress.floatValue = 0f
                                swipeUpStage2.floatValue = 0f
                                onBack()
                            }
                            -dragAcc >= upThreshold -> {
                                // 上滑过阈值：继续外翻补完到 180° 背面，再放大 + 模糊成背景
                                swipeLocked.value = true
                                swipeDragging.value = false
                                swipeScope.launch {
                                    val cur = swipeUpProgress.floatValue
                                    if (cur < 1f) {
                                        // 剩余角度越大给的时间越多，速度与手感一致（约 520ms 走完 180°）
                                        val ms = (520 * (1f - cur)).toInt().coerceAtLeast(90)
                                        animate(
                                            cur, 1f,
                                            animationSpec = tween(durationMillis = ms, easing = FastOutSlowInEasing),
                                        ) { v, _ -> swipeUpProgress.floatValue = v }
                                    }
                                    // 翻满 180° 到背面后才进入第二段：放大 + 模糊
                                    animate(
                                        swipeUpStage2.floatValue, 1f,
                                        animationSpec = tween(durationMillis = 260, easing = LinearEasing),
                                    ) { v, _ -> swipeUpStage2.floatValue = v }
                                    val list = albumsHolder.value
                                    val ac = list.size
                                    val album = if (ac > 0) {
                                        val r = ((centeredIndex.value - cloneHolder.value) % ac + ac) % ac
                                        list.getOrNull(r)
                                    } else null
                                    if (album != null) onSwipeUpPlay(album)
                                }
                            }
                            else -> {
                                // 未过阈值：回弹复位（回弹期间也锁住浏览，避免动画被横向操作打断）
                                swipeLocked.value = true
                                swipeDragging.value = false
                                swipeScope.launch {
                                    animate(
                                        swipeUpProgress.floatValue, 0f,
                                        animationSpec = tween(durationMillis = 160, easing = LinearEasing),
                                    ) { v, _ -> swipeUpProgress.floatValue = v }
                                    swipeUpDragPx.floatValue = 0f
                                    swipeLocked.value = false
                                }
                            }
                        }
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        dragAcc = 0f
                        var accX = 0f
                        var accY = 0f
                        var cursor = down.position
                        var decided = false
                        var ours = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = change.position.x - cursor.x
                            val dy = change.position.y - cursor.y
                            cursor = change.position
                            if (!decided) {
                                accX += dx
                                accY += dy
                                if (abs(accX) > slop || abs(accY) > slop) {
                                    decided = true
                                    // 方向锁定：竖向分量占优 = 上滑翻卡，由本手势全权接管；
                                    // 横向占优 = 普通左右浏览，放行给 LazyRow，不消费。
                                    ours = abs(accY) >= abs(accX)
                                    if (!ours) break
                                    if (!swipeLocked.value) {
                                        swipeDragging.value = true
                                        swipeUpDragPx.floatValue = 0f
                                        swipeUpStage2.floatValue = 0f
                                    }
                                } else {
                                    continue
                                }
                            }
                            if (ours) {
                                // 在 Initial 阶段就消费位移，横向 LazyRow / 点击拿不到移动事件
                                change.consume()
                                if (!swipeLocked.value) {
                                    dragAcc += dy
                                    if (dragAcc < 0f) {
                                        // 上滑：卡片跟手翻转（进度 0..1 对应 0..180°）
                                        swipeUpDragPx.floatValue = -dragAcc
                                        swipeUpProgress.floatValue = (-dragAcc / upSpan).coerceIn(0f, 1f)
                                    } else {
                                        swipeUpDragPx.floatValue = 0f
                                        swipeUpProgress.floatValue = 0f
                                    }
                                }
                            }
                        }
                        if (ours) {
                            settle()
                        } else {
                            swipeDragging.value = false
                        }
                    }
                }
        ) {
            CoverFlow(
                state = state,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = !swipeBusy,
                params = CoverFlowParams(
                    size = sizeFraction,
                    offset = 0.4f,
                    angle = 55f,
                    shift = 0.4f,
                    zoom = 0.8f,
                    mirror = true,
                ),
            ) {
                items(
                    contentCount,
                    key = { it },
                    // 叠放层级用「content 下标与中心的同步距离」计算：不依赖异步测量，
                    // 回环平移整组重建的首帧叠放顺序也正确 —— 根治左右卡片闪一下。
                    zIndexHint = { c ->
                        1f - (abs(c - centeredIndex.value).toFloat().coerceAtMost(10f)) * 0.01f
                    },
                ) { c ->
                    val real = realOf(c)
                    // 展开渲染（v1.74 恢复，受设置开关控制）：alpha/scale 的计算放在
                    // graphicsLayer lambda 里（绘制阶段读取状态，动画每帧只重绘不重组）。
                    // 动画结束后 lambda 短路恒为 1，滑动/回环零透明度变化。
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                // 展开动画（v1.74 恢复）：alpha/scale 在绘制阶段计算，动画每帧只重绘不重组
                                var a = 1f
                                var sc = 1f
                                if (animActive.value) {
                                    val start = startContentIdx.value
                                    val isCenterAnim = c == start
                                    val appear = if (isCenterAnim) 1f else {
                                        val dist = abs(c - start).toFloat()
                                        (animProgress.value * 5.5f - dist).coerceIn(0f, 1f)
                                    }
                                    a = appear
                                    sc = if (isCenterAnim) 1f else 0.45f + 0.55f * appear
                                }
                                // 上滑播放整张专辑（v1.77）：中心卡片跟手向上翻转 + 放大 + 模糊成背景，
                                // 其余卡片随进度淡出
                                val up = swipeUpProgress.floatValue
                                val bloom = swipeUpStage2.floatValue
                                val isCenteredCard = c == centeredIndex.value
                                if (up > 0.001f || bloom > 0.001f) {
                                    if (isCenteredCard) {
                                        val dn = this.density
                                        // 阶段1：外翻（正向 rotationX，0..180°），不再内翻
                                        rotationX = 180f * up
                                        translationY = -20f * dn * up
                                        // 相机距离适当拉远，0..180° 全程透视自然，不在 90° 附近夸张变形
                                        cameraDistance = 20f * dn
                                        // 阶段2：翻满 180° 到背面后才放大 + 模糊成背景
                                        sc *= 1f + 0.9f * bloom
                                        if (Build.VERSION.SDK_INT >= 31) {
                                            val r = bloom * 26f * dn
                                            if (r > 0.6f) {
                                                renderEffect = RenderEffect
                                                    .createBlurEffect(r, r, Shader.TileMode.CLAMP)
                                                    .asComposeRenderEffect()
                                            } else {
                                                renderEffect = null
                                            }
                                        }
                                    } else {
                                        // 其余卡片在「放大+模糊」阶段淡出（翻转阶段保持不变）
                                        a *= (1f - 0.9f * bloom).coerceIn(0f, 1f)
                                    }
                                } else {
                                    rotationX = 0f
                                    translationY = 0f
                                    renderEffect = null
                                }
                                alpha = a
                                scaleX = sc
                                scaleY = sc
                            }
                    ) {
                        val album = albums.getOrNull(real)
                        if (album != null) {
                            // 正面：翻转未过半（0..90°）时可见
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = if (swipeUpProgress.floatValue < 0.5f) 1f else 0f }
                            ) {
                                AlbumArtContent(album = album)
                            }
                            // 背面：仅中心卡片挂载；内层再翻 180° 抵消父层旋转，到 180° 时正立展示背面
                            if (c == centeredIndex.value) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            rotationX = 180f
                                            alpha = if (swipeUpProgress.floatValue >= 0.5f) 1f else 0f
                                        }
                                ) {
                                    AlbumBackContent(album = album)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 底部居中：当前专辑名 / 歌手 / 曲目数（content 下标 → 真实专辑）
        val currentAlbum = albums.getOrNull(realOf(centeredIndex.value))
        val nameShadow = Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 4f)
        val isNowPlaying = currentAlbum != null && index in 0..tracks.lastIndex &&
            index in currentAlbum.trackIndices

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp, start = 10.dp, end = 10.dp)
                // 上滑时底部信息随卡片翻起一起淡出（阶段2）
                .graphicsLayer { alpha = (1f - swipeUpStage2.floatValue).coerceIn(0f, 1f) },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = currentAlbum?.name ?: "",
                    fontSize = 14.sp,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    color = Color.White,
                    style = TextStyle(shadow = nameShadow),
                )
                if (isNowPlaying) {
                    Spacer(Modifier.width(5.dp))
                    PlayingWave(color = Color(0xFF8FD8FF))
                }
            }
            Text(
                text = currentAlbum?.artist ?: "",
                fontSize = 10.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                color = Color.White,
                style = TextStyle(shadow = nameShadow),
            )
            Text(
                text = currentAlbum?.let { "${it.trackCount} 首 · 点按 / 上滑播放" } ?: "",
                fontSize = 9.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                color = Color(0xAAFFFFFF),
                style = TextStyle(shadow = nameShadow),
            )
        }
    }
}

/** 触发一次短促马达震动（时长/强度可在设置页自定义，默认 12ms / 默认强度） */
@Suppress("DEPRECATION")
private fun buzz(vibrator: Vibrator?, durationMs: Int, amplitude: Int) {
    if (vibrator == null) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        vibrator.vibrate(VibrationEffect.createOneShot(durationMs.toLong(), amplitude))
    } else {
        vibrator.vibrate(durationMs.toLong())
    }
}

/** 一次 layoutInfo 遍历同时求出：最靠近视口中心的项下标（-1 = 首尾 spacer）
 *  和它相对视口中心的像素偏移（兜底归中判断用）。 */
private fun centeredSnapshot(listState: LazyListState): Pair<Int, Float> {
    val layout = listState.layoutInfo
    val viewportCenter = layout.viewportSize.width / 2f
    var best = -1
    var bestDist = Float.MAX_VALUE
    var bestOff = 0f
    for (item in layout.visibleItemsInfo) {
        val center = item.offset + item.size / 2f
        val d = abs(center - viewportCenter)
        if (d < bestDist) {
            bestDist = d
            best = item.index
            bestOff = center - viewportCenter
        }
    }
    return Pair(best, bestOff)
}

/** 专辑封面内容：铺满方形封面 + 轻微边框（无封面显示音符占位） */
@Composable
private fun AlbumArtContent(album: Album) {
    val context = LocalContext.current
    // 根治「循环一圈黑白 / 边缘闪卡」：不再用 AsyncImage 异步加载（复用/回环换 model
    // 的首帧必闪占位），改为直接画缓存中的位图 —— 同步、同帧、克隆共享同一张位图。
    var bmp by remember(album.albumId, album.customCoverUri) {
        mutableStateOf(CoverCache.get(album))
    }
    LaunchedEffect(album.albumId, album.customCoverUri) {
        if (bmp == null) {
            // 串行现场解码（Mutex 串行化）：滑动中多张未缓存卡片同时并发解码会
            // 打满 CPU 小核、音频线程被饿死 → 一滑动音乐就断续。串行后峰值减半。
            CoverCache.decodeLive(context, album)?.let {
                CoverCache.put(album, it)
                bmp = it
            }
        }
    }
    val bitmap = bmp
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF161616))
            .border(1.dp, Color(0x33FFFFFF))
    ) {
        Icon(
            imageVector = Icons.Filled.Album,
            contentDescription = null,
            tint = Color(0x55FFFFFF),
            modifier = Modifier
                .size(48.dp)
                .align(Alignment.Center),
        )
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = album.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/** 专辑背面（v1.80）：深色卡面 + 封面暗化铺底 + 专辑名/歌手/曲数，翻满 180° 后展示 */
@Composable
private fun AlbumBackContent(album: Album) {
    val context = LocalContext.current
    var bmp by remember(album.albumId, album.customCoverUri) {
        mutableStateOf(CoverCache.get(album))
    }
    LaunchedEffect(album.albumId, album.customCoverUri) {
        if (bmp == null) {
            CoverCache.decodeLive(context, album)?.let {
                CoverCache.put(album, it)
                bmp = it
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121419))
            .border(1.dp, Color(0x40FFFFFF))
    ) {
        bmp?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.28f },
                contentScale = ContentScale.Crop,
            )
        }
        Box(Modifier.fillMaxSize().background(Color(0x99000000)))
        Column(
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = album.name,
                fontSize = 11.sp,
                maxLines = 2,
                textAlign = TextAlign.Center,
                color = Color.White,
            )
            Spacer(Modifier.size(3.dp))
            Text(
                text = album.artist,
                fontSize = 8.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                color = Color(0xCCFFFFFF),
            )
            Spacer(Modifier.size(5.dp))
            Box(Modifier.size(width = 18.dp, height = 1.dp).background(Color(0x66FFFFFF)))
            Spacer(Modifier.size(5.dp))
            Text(
                text = "${album.trackCount} 首",
                fontSize = 8.sp,
                color = Color(0x99FFFFFF),
            )
        }
    }
}

/** 「正在播放」声波标识：三根圆头声波柱，高度此消彼长地无限起伏 */
@Composable
private fun PlayingWave(
    modifier: Modifier = Modifier,
    color: Color = Color.White,
) {
    val transition = rememberInfiniteTransition(label = "playing-wave")
    val h1 by transition.animateFloat(
        0.30f, 1.00f,
        animationSpec = infiniteRepeatable(tween(380, easing = LinearEasing), RepeatMode.Reverse),
        label = "wave-bar-1",
    )
    val h2 by transition.animateFloat(
        1.00f, 0.35f,
        animationSpec = infiniteRepeatable(tween(460, easing = LinearEasing), RepeatMode.Reverse),
        label = "wave-bar-2",
    )
    val h3 by transition.animateFloat(
        0.45f, 0.95f,
        animationSpec = infiniteRepeatable(tween(340, easing = LinearEasing), RepeatMode.Reverse),
        label = "wave-bar-3",
    )
    Canvas(modifier = modifier.size(width = 15.dp, height = 11.dp)) {
        val barW = size.width * 0.20f
        val gap = (size.width - barW * 3f) / 2f
        val radius = CornerRadius(barW / 2f)
        listOf(h1, h2, h3).forEachIndexed { i, p ->
            val h = (size.height * p).coerceAtLeast(barW)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barW + gap), (size.height - h) / 2f),
                size = Size(barW, h),
                cornerRadius = radius,
            )
        }
    }
}
