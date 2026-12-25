package protect.card_locker

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.util.AttributeSet
import android.util.Log
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.OverScroller
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import protect.card_locker.shared.ForegroundColorHelper
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Apple Wallet / stackd-inspired overlapping card stack.
 * Collapsed: cards fan down from the top, each covered card showing its header strip,
 * and the last card shown in full. Tapping a card lifts it to the top with a white strip
 * showing the code text (and edit/details actions) and a large scannable barcode panel
 * below it, while the rest fan out underneath and run under the floating bottom bar.
 */
class StackCardsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    interface Listener {
        fun onStackCardDetails(cardId: Int)
        fun onStackCardEdit(cardId: Int)
    }

    var listener: Listener? = null

    private val cards = ArrayList<LoyaltyCard>()
    private val viewsByCardId = HashMap<Int, View>()
    private val boundSignatures = HashMap<Int, String>()
    private val iconCache = HashMap<Int, Bitmap?>()
    private val barcodeCache = LinkedHashMap<String, Bitmap>(16, 0.75f, true)
    private val openBarcodePanel: View =
        LayoutInflater.from(context).inflate(R.layout.stack_open_barcode_panel, this, false)

    private var selectedCardId: Int = -1
    private var openProgress: Float = 0f
    private var progressAnimator: ValueAnimator? = null

    private var scrollPx: Float = 0f
    private var maxScrollPx: Float = 0f
    private val scroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null
    private var lastTouchY = 0f
    private var downTouchY = 0f
    private var downTouchX = 0f
    private var isDragging = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val density = resources.displayMetrics.density
    private val sideMarginPx = (12 * density).roundToInt()
    private val topOffsetPx = (8 * density).roundToInt()
    private val bottomEndMarginPx = (24 * density).roundToInt()
    private val peekPx = (58 * density).roundToInt()
    private val barcodeGapPx = (12 * density).roundToInt()
    private val pileTopGapPx = (14 * density).roundToInt()
    private val unitZ = (1 * density)

    private val openInterpolator = PathInterpolator(0.2f, 0f, 0f, 1f)

    init {
        openBarcodePanel.setOnClickListener { }
        openBarcodePanel.isClickable = false
        openBarcodePanel.visibility = View.GONE
        addView(openBarcodePanel)
    }

    fun setCards(newCards: List<LoyaltyCard>) {
        val oldIds = cards.mapTo(HashSet()) { it.id }
        val newIds = newCards.mapTo(HashSet()) { it.id }

        for (oldId in oldIds) {
            if (oldId !in newIds) {
                viewsByCardId.remove(oldId)?.let { removeView(it) }
                boundSignatures.remove(oldId)
                iconCache.remove(oldId)
            }
        }

        cards.clear()
        cards.addAll(newCards)

        if (selectedCardId != -1 && cards.none { it.id == selectedCardId }) {
            progressAnimator?.cancel()
            selectedCardId = -1
            openProgress = 0f
        }

        removeAllViews()
        for (card in cards) {
            val view = viewsByCardId[card.id] ?: createCardView(card.id)
            viewsByCardId[card.id] = view
            bindCardView(view, card)
            addView(view)
        }
        addView(openBarcodePanel)

        if (selectedCardId != -1) {
            val pos = cards.indexOfFirst { it.id == selectedCardId }
            if (pos >= 0) ensureBarcodeForPosition(pos)
        }

        requestLayout()
        post { layoutStack() }
    }

    private fun createCardView(cardId: Int): View {
        val view = LayoutInflater.from(context).inflate(R.layout.card_stack_item, this, false)
        val stackBg = view.findViewById<FrameLayout>(R.id.stackBg)
        stackBg.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, (20 * density))
            }
        }
        stackBg.clipToOutline = true

        view.setOnClickListener { onCardTapped(cardId) }
        view.setOnLongClickListener {
            openDetailsById(cardId)
            true
        }
        view.findViewById<ImageButton>(R.id.stackDetailsButton).setOnClickListener { openDetailsById(cardId) }
        view.findViewById<ImageButton>(R.id.stackEditButton).setOnClickListener { openEditById(cardId) }
        setCardActionsInteractive(view, false)
        return view
    }

    private fun setCardActionsInteractive(view: View, interactive: Boolean) {
        val editBtn = view.findViewById<ImageButton>(R.id.stackEditButton)
        val detailsBtn = view.findViewById<ImageButton>(R.id.stackDetailsButton)
        editBtn.isEnabled = interactive
        editBtn.isClickable = interactive
        detailsBtn.isEnabled = interactive
        detailsBtn.isClickable = interactive
    }

    private fun codeValue(card: LoyaltyCard): String =
        card.barcodeId?.takeIf { it.isNotEmpty() } ?: card.cardId.orEmpty()

    private fun canRenderBarcode(card: LoyaltyCard): Boolean = codeValue(card).isNotEmpty()

    private fun bindCardView(view: View, card: LoyaltyCard) {
        val signature = "${card.store}|${card.cardId}|${card.headerColor}"
        val logoThumb = view.findViewById<ImageView>(R.id.stackLogoSmall)
        val logoLarge = view.findViewById<ImageView>(R.id.stackLogoLarge)
        val logoText = view.findViewById<TextView>(R.id.stackLogoText)
        val bg = view.findViewById<FrameLayout>(R.id.stackBg)
        val storeText = view.findViewById<TextView>(R.id.stackStoreName)
        val tailText = view.findViewById<TextView>(R.id.stackCardTail)
        val codeText = view.findViewById<TextView>(R.id.stackCodeText)

        val headerColor = Utils.getHeaderColor(context, card)
        val icon = if (boundSignatures[card.id] == signature && iconCache.containsKey(card.id)) iconCache[card.id] else card.getImageThumbnail(context).also {
            iconCache[card.id] = it
        }
        val bgColor = Utils.getLogoBackgroundColor(icon) ?: headerColor
        val fgColor = if (ForegroundColorHelper.needsDarkForeground(bgColor)) Color.BLACK else Color.WHITE

        bg.setBackgroundColor(bgColor)
        storeText.text = card.store
        storeText.setTextColor(fgColor)
        storeText.alpha = 0.96f

        val codeVal = codeValue(card)
        tailText.text = if (codeVal.length >= 4) "••• " + codeVal.takeLast(4) else ""
        tailText.setTextColor(fgColor)
        tailText.alpha = 0.8f
        codeText.text = codeVal

        logoLarge.setImageBitmap(icon)
        logoText.setTextColor(fgColor)
        if (icon == null) {
            logoLarge.visibility = View.GONE
            logoText.visibility = View.VISIBLE
            logoText.text = card.store
        } else {
            logoLarge.visibility = View.VISIBLE
            logoText.visibility = View.GONE
        }
        if (icon != null) {
            logoThumb.visibility = View.VISIBLE
            logoThumb.setImageBitmap(icon)
        } else {
            logoThumb.visibility = View.GONE
        }
        boundSignatures[card.id] = signature
    }

    fun closeOpenCard(): Boolean {
        if (selectedCardId == -1 && openProgress == 0f) return false
        closeCard()
        return true
    }

    private fun onCardTapped(cardId: Int) {
        if (isDragging) return
        if (selectedCardId == -1) {
            val pos = cards.indexOfFirst { it.id == cardId }
            if (pos >= 0) openCard(pos)
        } else {
            closeCard()
        }
    }

    private fun openCard(pos: Int) {
        scroller.forceFinished(true)
        selectedCardId = cards[pos].id
        ensureBarcodeForPosition(pos)
        animateProgressTo(1f)
    }

    private fun closeCard() {
        animateProgressTo(0f) {
            if (openProgress < 0.001f) selectedCardId = -1
        }
    }

    private fun openDetailsById(cardId: Int) {
        listener?.onStackCardDetails(cardId)
    }

    private fun openEditById(cardId: Int) {
        if (openProgress < 0.9f) return
        listener?.onStackCardEdit(cardId)
    }

    private fun animateProgressTo(target: Float, onEnd: (() -> Unit)? = null) {
        progressAnimator?.cancel()
        val start = openProgress
        progressAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = (360L * if (target > start) 1f else 0.85f).toLong()
            interpolator = openInterpolator
            addUpdateListener { anim ->
                openProgress = anim.animatedValue as Float
                layoutStack()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (target == 0f && openProgress < 0.001f) {
                        openProgress = 0f
                        selectedCardId = -1
                    }
                    onEnd?.invoke()
                }
            })
            start()
        }
    }

    private fun ensureBarcodeForPosition(pos: Int) {
        if (pos !in cards.indices) return
        val card = cards[pos]
        val code = codeValue(card)
        val bigImage = openBarcodePanel.findViewById<ImageView>(R.id.openBigBarcode)
        val fallbackText = openBarcodePanel.findViewById<TextView>(R.id.openBigBarcodeText)
        if (code.isEmpty()) {
            bigImage.tag = null
            bigImage.setImageDrawable(null)
            fallbackText.visibility = View.GONE
            return
        }

        val type = card.barcodeType
        val primaryFormat = if (type != null && type.isSupported) type.format() else BarcodeFormat.CODE_128
        val encoding = card.barcodeEncoding ?: StandardCharsets.ISO_8859_1
        val cacheKey = "${card.id}:${primaryFormat.name}:${code}:${encoding.name()}"
        bigImage.tag = cacheKey

        val showTextFallback = {
            bigImage.setImageDrawable(null)
            fallbackText.text = code
            fallbackText.visibility = View.VISIBLE
        }

        val cached = synchronized(barcodeCache) { barcodeCache[cacheKey] }
        if (cached != null) {
            fallbackText.visibility = View.GONE
            bigImage.visibility = View.VISIBLE
            bigImage.setImageBitmap(cached)
            return
        }

        bigImage.visibility = View.VISIBLE
        showTextFallback()
        Thread {
            val hints = HashMap<EncodeHintType, Any>()
            if (encoding.name() != StandardCharsets.ISO_8859_1.name()) {
                hints[EncodeHintType.CHARACTER_SET] = encoding
            }
            val isSquare = primaryFormat == BarcodeFormat.QR_CODE ||
                primaryFormat == BarcodeFormat.AZTEC ||
                primaryFormat == BarcodeFormat.DATA_MATRIX ||
                primaryFormat == BarcodeFormat.MAXICODE
            val bw = if (isSquare) 800 else 1600
            val bh = if (isSquare) 800 else 520

            val matrix = try {
                MultiFormatWriter().encode(code, primaryFormat, bw, bh, hints)
            } catch (e: Exception) {
                if (primaryFormat != BarcodeFormat.CODE_128) {
                    Log.i("StackCardsView", "Fallback to CODE_128 for barcode preview: ${e.message}")
                    try {
                        MultiFormatWriter().encode(code, BarcodeFormat.CODE_128, 1600, 520, hints)
                    } catch (e2: Exception) {
                        Log.w("StackCardsView", "Failed to render fallback barcode", e2)
                        null
                    }
                } else {
                    Log.w("StackCardsView", "Failed to render CODE_128 barcode", e)
                    null
                }
            }

            val bitmap = if (matrix != null) {
                val mw = matrix.width
                val mh = matrix.height
                val pixels = IntArray(mw * mh)
                for (y in 0 until mh) {
                    val row = y * mw
                    for (x in 0 until mw) {
                        pixels[row + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                    }
                }
                Bitmap.createBitmap(pixels, mw, mh, Bitmap.Config.ARGB_8888)
            } else {
                null
            }

            if (bitmap != null) {
                synchronized(barcodeCache) {
                    barcodeCache[cacheKey] = bitmap
                    while (barcodeCache.size > 12) {
                        val eldest = barcodeCache.entries.iterator().next().key
                        barcodeCache.remove(eldest)
                    }
                }
            }
            post {
                if (bigImage.tag == cacheKey) {
                    if (bitmap != null) {
                        fallbackText.visibility = View.GONE
                        bigImage.visibility = View.VISIBLE
                        bigImage.setImageBitmap(bitmap)
                    } else {
                        showTextFallback()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun selectedCardOrNull(): LoyaltyCard? {
        val pos = cards.indexOfFirst { it.id == selectedCardId }
        return if (pos >= 0) cards[pos] else null
    }

    private fun hasBarcodePanel(card: LoyaltyCard?): Boolean = card != null && canRenderBarcode(card)

    private fun computePanelHeight(cardW: Int, panelShown: Boolean, square: Boolean): Int {
        if (!panelShown) return 0
        val availableBelow = (height - (topOffsetPx + (cardW * (53.98f / 85.6f)).roundToInt() + 2 * barcodeGapPx)).coerceAtLeast(0)
        val desired = if (square) min(cardW * 0.92f, dp(340)) else min(cardW * 0.40f, dp(200))
        val maxAllowed = (availableBelow * 0.56f).coerceAtLeast(dp(80))
        return min(desired, maxAllowed).roundToInt()
    }

    private fun dp(value: Int): Float = value * density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val cardW = max(0, w - 2 * sideMarginPx)
        val cardH = (cardW * (53.98f / 85.6f)).roundToInt()
        val ws = MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY)
        val hs = MeasureSpec.makeMeasureSpec(cardH, MeasureSpec.EXACTLY)
        for (i in 0 until cards.size) {
            if (i < childCount) getChildAt(i).measure(ws, hs)
        }
        if (openBarcodePanel.parent === this) {
            val sel = selectedCardOrNull()
            val panelH = computePanelHeight(cardW, hasBarcodePanel(sel), sel?.barcodeType?.isSquare == true)
            openBarcodePanel.measure(ws, MeasureSpec.makeMeasureSpec(panelH, MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutStack()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        layoutStack()
    }

    private fun collapsedY(i: Int): Float = topOffsetPx + i * peekPx - scrollPx

    private fun layoutStack() {
        val count = cards.size
        if (count == 0 || width == 0 || height == 0) {
            openBarcodePanel.visibility = View.GONE
            return
        }
        val cardW = width - 2 * sideMarginPx
        val cardH = (cardW * (53.98f / 85.6f)).roundToInt()
        val viewBottom = height - bottomEndMarginPx

        val totalBottom = topOffsetPx + (count - 1) * peekPx + cardH
        maxScrollPx = max(0f, (totalBottom - viewBottom).toFloat())
        if (!isDragging && scroller.isFinished) {
            scrollPx = scrollPx.coerceIn(0f, maxScrollPx)
        }

        val selPos = cards.indexOfFirst { it.id == selectedCardId }
        val p = if (selPos >= 0) openProgress else 0f
        val selCard = if (selPos >= 0) cards[selPos] else null
        val showPanel = hasBarcodePanel(selCard)
        val panelH = computePanelHeight(cardW, showPanel, selCard?.barcodeType?.isSquare == true)

        val others = ArrayList<Int>(max(0, count - 1))
        if (selPos >= 0) {
            for (i in 0 until count) if (i != selPos) others.add(i)
        }
        val openPileTop = (topOffsetPx + cardH + (if (showPanel) barcodeGapPx + panelH else 0) + pileTopGapPx).toFloat()
        val pileSpan = (viewBottom - openPileTop).coerceAtLeast(dp(60))
        val openPileStep = if (others.size > 1) {
            (pileSpan / others.size).coerceIn(dp(10), dp(36))
        } else {
            dp(20)
        }

        for (i in 0 until count) {
            if (i >= childCount) break
            val child = getChildAt(i)
            val yCollapsed = collapsedY(i)
            val y: Float
            val z: Float
            if (selPos < 0 || p <= 0f) {
                y = yCollapsed
                z = i * unitZ
            } else if (i == selPos) {
                y = lerp(yCollapsed, topOffsetPx.toFloat(), p)
                z = (count + 10) * unitZ
            } else {
                val j = others.indexOf(i)
                val pileY = openPileTop + j * openPileStep
                y = lerp(yCollapsed, pileY, p)
                z = i * unitZ
            }

            child.translationZ = z
            child.layout(sideMarginPx, y.roundToInt(), sideMarginPx + cardW, y.roundToInt() + cardH)

            val strip = child.findViewById<View>(R.id.stackCodeStrip)
            val isOpenTarget = i == selPos && p > 0.02f
            strip.visibility = if (isOpenTarget) View.VISIBLE else View.GONE
            strip.alpha = p
            setCardActionsInteractive(child, i == selPos && p > 0.92f)

            val lift = if (i == selPos) -p * (40 * density) else 0f
            child.findViewById<ImageView>(R.id.stackLogoLarge).translationY = lift
            child.findViewById<TextView>(R.id.stackLogoText).translationY = lift
        }

        // Shared large barcode panel below open card, drawn above all cards.
        if (selPos >= 0 && showPanel && p > 0.02f) {
            openBarcodePanel.visibility = View.VISIBLE
            openBarcodePanel.alpha = p
            openBarcodePanel.isClickable = p > 0.5f
            val panelTop = lerp(
                collapsedY(selPos) + cardH + barcodeGapPx,
                (topOffsetPx + cardH + barcodeGapPx).toFloat(),
                p
            ).roundToInt()
            openBarcodePanel.measure(
                MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(panelH, MeasureSpec.EXACTLY)
            )
            openBarcodePanel.translationZ = (count + 12) * unitZ
            openBarcodePanel.layout(sideMarginPx, panelTop, sideMarginPx + cardW, panelTop + panelH)
        } else {
            openBarcodePanel.visibility = View.GONE
        }
    }

    private fun lerp(start: Float, stop: Float, fraction: Float): Float =
        start + (stop - start) * fraction

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollPx = scroller.currY.toFloat()
            layoutStack()
            postInvalidateOnAnimation()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchY = ev.y
                downTouchY = ev.y
                downTouchX = ev.x
                isDragging = false
                scroller.forceFinished(true)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                if (!isDragging && openProgress == 0f && selectedCardId == -1) {
                    val dy = abs(ev.y - downTouchY)
                    val dx = abs(ev.x - downTouchX)
                    if (dy > touchSlop && dy > dx) {
                        isDragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return isDragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!isDragging) return super.onTouchEvent(ev)
        velocityTracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dy = lastTouchY - ev.y
                lastTouchY = ev.y
                val next = scrollPx + dy
                scrollPx = when {
                    next < 0f -> scrollPx + dy * 0.35f
                    next > maxScrollPx -> scrollPx + dy * 0.35f
                    else -> next
                }
                layoutStack()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val velocityY = velocityTracker?.let {
                    it.computeCurrentVelocity(1000)
                    it.yVelocity
                } ?: 0f
                val startScroll = scrollPx.roundToInt()
                val maxS = maxScrollPx.roundToInt()
                if (startScroll !in 0..maxS) {
                    scroller.springBack(0, startScroll, 0, 0, 0, maxS)
                } else {
                    scroller.fling(0, startScroll, 0, (-velocityY).roundToInt(), 0, 0, 0, maxS)
                }
                isDragging = false
                velocityTracker?.recycle()
                velocityTracker = null
                postInvalidateOnAnimation()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                val startScroll = scrollPx.roundToInt()
                scroller.springBack(0, startScroll, 0, 0, 0, maxScrollPx.roundToInt())
                isDragging = false
                velocityTracker?.recycle()
                velocityTracker = null
                postInvalidateOnAnimation()
                return true
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        progressAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
