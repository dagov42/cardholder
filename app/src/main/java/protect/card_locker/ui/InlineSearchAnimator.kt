package protect.card_locker.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.core.animation.doOnEnd
import androidx.interpolator.view.animation.FastOutLinearInInterpolator
import androidx.interpolator.view.animation.FastOutSlowInInterpolator

object InlineSearchAnimator {
    private val runningAnimators = HashMap<View, ValueAnimator>()
    private val hidingViews = HashSet<View>()

    fun isOpen(container: View): Boolean {
        return container.visibility == View.VISIBLE && !hidingViews.contains(container)
    }

    fun toggle(container: View, input: EditText, onClearFilter: () -> Unit) {
        if (isOpen(container)) {
            hide(container, input, onClearFilter)
        } else {
            show(container, input)
        }
    }

    fun show(container: View, input: EditText) {
        val wasHiding = hidingViews.contains(container)
        cancelRunning(container)
        hidingViews.remove(container)

        val startVisibility = container.visibility
        container.visibility = View.VISIBLE

        val parentWidth = (container.parent as? View)?.width ?: 0
        val widthSpec = View.MeasureSpec.makeMeasureSpec(
            if (parentWidth > 0) parentWidth else container.resources.displayMetrics.widthPixels,
            View.MeasureSpec.EXACTLY
        )
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        container.measure(widthSpec, heightSpec)
        val targetHeight = container.measuredHeight.coerceAtLeast(1)
        val startHeight = if (wasHiding && container.height > 0) container.height else 0

        if (!animationsEnabled(container.context)) {
            val lp = container.layoutParams
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            container.layoutParams = lp
            container.alpha = 1f
            container.translationY = 0f
            focusInput(input)
            return
        }

        val startAlpha = if (wasHiding) container.alpha else 0f
        val startTy = if (wasHiding) container.translationY else -dp(container.context, 12f)
        if (!wasHiding) {
            container.alpha = startAlpha
            container.translationY = startTy
            val lp = container.layoutParams
            lp.height = startHeight
            container.layoutParams = lp
        }

        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 260L
        animator.interpolator = FastOutSlowInInterpolator()
        var cancelled = false
        animator.addUpdateListener { animation ->
            val f = animation.animatedValue as Float
            val lp = container.layoutParams
            lp.height = (startHeight + (targetHeight - startHeight) * f).toInt()
            container.layoutParams = lp
            container.alpha = startAlpha + (1f - startAlpha) * f
            container.translationY = startTy * (1f - f)
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled && runningAnimators[container] === animator) {
                    runningAnimators.remove(container)
                    hidingViews.remove(container)
                    if (container.visibility == View.VISIBLE) {
                        val lp = container.layoutParams
                        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        container.layoutParams = lp
                        container.alpha = 1f
                        container.translationY = 0f
                    }
                }
            }
        })
        runningAnimators[container] = animator
        animator.start()
        focusInput(input)
    }

    fun hide(container: View, input: EditText, onClearFilter: () -> Unit) {
        if (container.visibility != View.VISIBLE || hidingViews.contains(container)) {
            return
        }
        onClearFilter()
        cancelRunning(container)

        if (!animationsEnabled(container.context)) {
            hidingViews.remove(container)
            container.visibility = View.GONE
            val lp = container.layoutParams
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            container.layoutParams = lp
            container.alpha = 1f
            container.translationY = 0f
            return
        }

        hidingViews.add(container)
        val startHeight = if (container.height > 0) {
            container.height
        } else {
            container.measure(
                View.MeasureSpec.makeMeasureSpec(
                    (container.parent as? View)?.width ?: container.resources.displayMetrics.widthPixels,
                    View.MeasureSpec.EXACTLY
                ),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            container.measuredHeight
        }
        val startAlpha = container.alpha
        val startTy = container.translationY
        val endTy = -dp(container.context, 8f)

        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 210L
        animator.interpolator = FastOutLinearInInterpolator()
        var cancelled = false
        animator.addUpdateListener { animation ->
            val f = animation.animatedValue as Float
            val lp = container.layoutParams
            lp.height = (startHeight * (1f - f)).toInt().coerceAtLeast(0)
            container.layoutParams = lp
            container.alpha = startAlpha * (1f - f)
            container.translationY = startTy + (endTy - startTy) * f
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled && runningAnimators[container] === animator) {
                    runningAnimators.remove(container)
                    hidingViews.remove(container)
                    container.visibility = View.GONE
                    val lp = container.layoutParams
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    container.layoutParams = lp
                    container.alpha = 1f
                    container.translationY = 0f
                }
            }
        })
        runningAnimators[container] = animator
        animator.start()
    }

    private fun cancelRunning(container: View) {
        runningAnimators.remove(container)?.cancel()
    }

    private fun focusInput(input: EditText) {
        input.post {
            input.requestFocus()
            val imm = input.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun animationsEnabled(context: Context): Boolean {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1.0f
        )
        return scale > 0f
    }

    private fun dp(context: Context, value: Float): Float {
        return value * context.resources.displayMetrics.density
    }
}
