package com.smart.smartintervaltimer

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import com.google.android.gms.maps.MapView

/**
 * MapView, która blokuje przejmowanie gestów przez nadrzędne ScrollView
 * (pozwala przesuwać/skalować mapę bez przesuwania całego ekranu).
 *
 * Używana wyłącznie z XML, więc wystarczy konstruktor (Context, AttributeSet).
 */
class ScrollSafeMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet
) : MapView(context, attrs) {

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        // dalej standardowa obsługa mapy (zoom, pan itd.)
        return super.dispatchTouchEvent(ev)
    }
}

