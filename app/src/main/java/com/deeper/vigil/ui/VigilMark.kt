package com.deeper.vigil.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.deeper.vigil.R

/**
 * The owner's own mark, shown exactly as he drew it. The PNG in drawable-nodpi is his artwork
 * with the black background turned transparent, so it sits on whatever surface it is placed on.
 */
@Composable
fun VigilMark(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.vigil_mark),
        contentDescription = "Vigil",
        modifier = modifier,
    )
}
