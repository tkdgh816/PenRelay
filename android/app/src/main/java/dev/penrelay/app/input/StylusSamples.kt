package dev.penrelay.app.input

import android.view.MotionEvent

// historySize는 현재 표본의 인덱스로 사용한다.
internal fun MotionEvent.sampleAxis(pointer: Int, sample: Int, axis: Int): Float =
    if (sample == historySize) getAxisValue(axis, pointer) else getHistoricalAxisValue(axis, pointer, sample)
