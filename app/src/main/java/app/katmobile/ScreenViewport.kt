package app.katmobile

internal object ScreenViewport {
    fun available(width:Int,height:Int,horizontalInsets:Int,verticalInsets:Int):Pair<Int,Int> =
        (width-horizontalInsets).coerceAtLeast(1) to (height-verticalInsets).coerceAtLeast(1)
}
