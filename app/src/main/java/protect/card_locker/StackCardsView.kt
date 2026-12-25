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
 * and the last card shown in full. Tapping a card lifts it to the top with a barcode strip
 * while the rest collapse into a tight pile at the bottom.
 */
class StackCardsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    interface Listener {
        fun onStackCardDetails(cardId: Int)
    }

    var listener: Listener? = null

    private val cards = ArrayList<LoyaltyCard>()
    private val viewsByCardId = HashMap<Int, View>()
    private val boundSignatures = HashMap<Int, String>()
    private val iconCache = HashMap<Int, Bitmap?>()
    private val barcodeCache = LinkedHashMap<String, Bitmap>(16, 0.75f, true)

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
    private val bottomInsetPx = (118 * density).roundToInt()
    private val peekPx = (58 * density).roundToInt()
    private val pileGapPx = (10 * density).roundToInt()
    private val pilePeekPx = (38 * density).roundToInt()
    private val unitZ = (1 * density)

    private val openInterpolator = PathInterpolator(0.2f, 0f, 0f, 1f)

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
        val detailsBtn = view.findViewById<ImageButton>(R.id.stackDetailsButton)
        detailsBtn.setOnClickListener { openDetailsById(cardId) }
        detailsBtn.isClickable = false
        return view
    }

    private fun bindCardView(view: View, card: LoyaltyCard) {
        val signature = "${card.store}|${card.cardId}|${card.headerColor}"
        val logoThumb = view.findViewById<ImageView>(R.id.stackLogoSmall)
        val logoLarge = view.findViewById<ImageView>(R.id.stackLogoLarge)
        val bg = view.findViewById<FrameLayout>(R.id.stackBg)
        val storeText = view.findViewById<TextView>(R.id.stackStoreName)
        val tailText = view.findViewById<TextView>(R.id.stackCardTail)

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

        val codeVal = card.barcodeId?.takeIf { it.isNotEmpty() } ?: card.cardId.orEmpty()
        tailText.text = if (codeVal.length >= 4) "••• " + codeVal.takeLast(4) else ""
        tailText.setTextColor(fgColor)
        tailText.alpha = 0.8f

        logoLarge.setImageBitmap(icon)
        val logoText = view.findViewById<TextView>(R.id.stackLogoText)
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

    fun isCardOpen(): Boolean = selectedCardId != -1 || openProgress > 0f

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
        if (openProgress < 0.9f && selectedCardId == cardId) return
        listener?.onStackCardDetails(cardId)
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
                    if (target == 0f && !isCardCloseSuperseded(animation)) {
                        openProgress = 0f
                        selectedCardId = -1
                    }
                    onEnd?.invoke()
                }
            })
            start()
        }
    }

    private fun isCardCloseSuperseded(animation: android.animation.Animator): Boolean = openProgress > 0.001f

    private fun ensureBarcodeForPosition(pos: Int) {
        if (pos !in cards.indices) return
        val card = cards[pos]
        val type = card.barcodeType
        val code = card.barcodeId?.takeIf { it.isNotEmpty() } ?: card.cardId.orEmpty()
        val view = viewsByCardId[card.id]
        val barcodeImage = view?.findViewById<ImageView>(R.id.stackBarcodeImage)
        if (type == null || !type.isSupported || code.isEmpty()) {
            val fallback = view?.findViewById<TextView>(R.id.stackBarcodeText)
            if (code.isNotEmpty() && fallback != null && barcodeImage != null) {
                barcodeImage.visibility = View.GONE
                fallback.text = code
                fallback.visibility = View.VISIBLE
            }
            return
        }

        val encoding = card.barcodeEncoding ?: StandardCharsets.ISO_8859_1
        val cacheKey = "${card.id}:${type.name()}:${code}:${encoding.name()}"

        val fallbackText = view?.findViewById<TextView>(R.id.stackBarcodeText)
        val showFallback = {
            barcodeImage?.visibility = View.GONE
            fallbackText?.text = code
            fallbackText?.visibility = View.VISIBLE
        }
        val cached = synchronized(barcodeCache) { barcodeCache[cacheKey] }
        if (cached != null) {
            fallbackText?.visibility = View.GONE
            barcodeImage?.visibility = View.VISIBLE
            barcodeImage?.setImageBitmap(cached)
            return
        }

        barcodeImage?.tag = cacheKey
        showFallback()
        Thread {
            val bitmap = try {
                val hints = HashMap<EncodeHintType, Any>()
                if (encoding.name() != StandardCharsets.ISO_8859_1.name()) {
                    hints[EncodeHintType.CHARACTER_SET] = encoding
                }
                val square = type.isSquare
                val bw = if (square) 480 else 1100
                val bh = if (square) 480 else 240
                val matrix: BitMatrix = MultiFormatWriter().encode(code, type.format(), bw, bh, hints)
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
            } catch (e: Exception) {
                Log.w("StackCardsView", "Failed to render barcode preview", e)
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
                post {
                    val target = view?.findViewById<ImageView>(R.id.stackBarcodeImage)
                    if (target?.tag == cacheKey) {
                        if (bitmap != null) {
                            view.findViewById<TextView>(R.id.stackBarcodeText)?.visibility = View.GONE
                            target.visibility = View.VISIBLE
                            target.setImageBitmap(bitmap)
                        } else {
                            target.visibility = View.GONE
                            view.findViewById<TextView>(R.id.stackBarcodeText)?.let { tv ->
                                tv.text = code
                                tv.visibility = View.VISIBLE
                            }
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val cardW = max(0, w - 2 * sideMarginPx)
        val cardH = (cardW * (53.98f / 85.6f)).roundToInt()
        val ws = MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY)
        val hs = MeasureSpec.makeMeasureSpec(cardH, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) {
            getChildAt(i).measure(ws, hs)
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
        val count = childCount
        if (count == 0 || width == 0 || height == 0) return
        val cardW = width - 2 * sideMarginPx
        val cardH = (cardW * (53.98f / 85.6f)).roundToInt()
        val viewH = (height - bottomInsetPx).coerceAtLeast(cardH + topOffsetPx)

        val totalBottom = topOffsetPx + (count - 1) * peekPx + cardH
        maxScrollPx = max(0f, (totalBottom - viewH).toFloat())
        if (!isDragging && scroller.isFinished) {
            scrollPx = scrollPx.coerceIn(0f, maxScrollPx)
        }

        val selPos = cards.indexOfFirst { it.id == selectedCardId }
        val p = if (selPos >= 0) openProgress else 0f

        val others = ArrayList<Int>(max(0, count - 1))
        if (selPos >= 0) {
            for (i in 0 until count) if (i != selPos) others.add(i)
        }
        val pileShown = min(others.size, 6)
        val pileTop = viewH - pilePeekPx - max(0, pileShown - 1) * pileGapPx

        for (i in 0 until count) {
            val child = getChildAt(i)
            val yCollapsed = collapsedY(i)
            val y: Float
            val z: Float
            if (selPos < 0 || p <= 0f) {
                y = yCollapsed
                z = i * unitZ
            } else if (i == selPos) {
                y = lerp(yCollapsed, topOffsetPx.toFloat(), p)
                z = (count + 5) * unitZ
            } else {
                val j = others.indexOf(i)
                val slot = max(0, j - (others.size - pileShown))
                val pileY = pileTop + slot * pileGapPx
                y = lerp(yCollapsed, pileY.toFloat(), p)
                z = i * unitZ
            }

            child.translationZ = z
            child.layout(sideMarginPx, y.roundToInt(), sideMarginPx + cardW, y.roundToInt() + cardH)

            val strip = child.findViewById<View>(R.id.stackBarcodeStrip)
            val isOpenTarget = i == selPos && p > 0.02f
            strip.visibility = if (isOpenTarget) View.VISIBLE else View.GONE
            strip.alpha = p
            val detailsBtn = child.findViewById<ImageButton>(R.id.stackDetailsButton)
            val interactive = i == selPos && p > 0.92f
            detailsBtn.isEnabled = interactive
            detailsBtn.isClickable = interactive
            detailsBtn.alpha = if (interactive) 1f else 0f

            val logoLarge = child.findViewById<ImageView>(R.id.stackLogoLarge)
            logoLarge.translationY = if (i == selPos) -p * (40 * density) else 0f
        }
    }

    private fun lerp(start: Float, stop: Float, fraction: Float): Float =
        start + (stop - start) * fraction

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        val clipBottom = height - bottomInsetPx
        canvas.save()
        if (clipBottom > 0) {
            canvas.clipRect(0, 0, width, clipBottom)
        }
        super.dispatchDraw(canvas)
        canvas.restore()
    }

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
