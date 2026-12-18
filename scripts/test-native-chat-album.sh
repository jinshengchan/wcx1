#!/usr/bin/env bash
# Run with a local kotlinc on PATH. These are synthetic views, not a WeChat device test.
set -eu
src="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/java/com/Johnny/wcx/features/items/chat/NativeChatAlbumSheet.kt"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
cat >"$tmp/Context.kt" <<'KOTLIN'
package android.content
open class Context
open class ContextWrapper(open val baseContext: Context) : Context()
class Intent(private val data: Map<String,String> = emptyMap()) {
    fun getStringExtra(key:String):String? {
        check(key == "local_media_picker_feature_provider")
        return data[key]
    }
}
KOTLIN
cat >"$tmp/Activity.kt" <<'KOTLIN'
package android.app
import android.content.*
open class Activity: ContextWrapper(Context()) {
    var intent: Intent? = null
    var isFinishing = false
    var isDestroyed = false
}
KOTLIN
cat >"$tmp/View.kt" <<'KOTLIN'
package android.view
class View(val context:android.content.Context)
KOTLIN
cat >"$tmp/Picker.kt" <<'KOTLIN'
package com.tencent.mm.plugin.picker
open class LocalMediaPickerUI: android.app.Activity()
class OtherPicker: LocalMediaPickerUI()
KOTLIN
cat >"$tmp/Test.kt" <<'KOTLIN'
package com.Johnny.wcx.features.items.chat
import android.content.*
import android.view.View
import com.tencent.mm.plugin.picker.*
import kotlin.math.abs

fun main() {
    var selected=40; var matched=0
    val mapper=NativeChatAlbumSheet({selected}) {_,_->matched++}
    fun intent(provider:String?)=Intent(if(provider==null) emptyMap() else mapOf(NativeChatAlbumSheet.PROVIDER_KEY to provider))
    fun checkFraction(got:Float, expect:Float)=check(abs(got-expect)<0.00001f) { "$got != $expect" }
    val host=LocalMediaPickerUI().apply{intent=intent(NativeChatAlbumSheet.CHAT_PROVIDER)}
    val panel=View(ContextWrapper(ContextWrapper(host)))
    // Chat + album: open with 40% saved, expand to full, collapse, then recreate at 90%.
    checkFraction(mapper.forRender(panel,1f),1f)
    checkFraction(mapper.forRender(panel,0.75f),0.4f)
    checkFraction(mapper.forRender(panel,0.875f),0.7f)
    checkFraction(mapper.forRender(panel,1f),1f)
    checkFraction(mapper.forRender(panel,0.875f),0.7f)
    checkFraction(mapper.forRender(panel,0.75f),0.4f)
    check(matched==1)
    selected=90
    val rotated=View(host)
    checkFraction(mapper.forRender(rotated,0.75f),0.9f)
    checkFraction(mapper.forRender(rotated,1f),1f)
    check(matched==2)
    // Same newer Activity reused for an unrelated provider or missing route: no action.
    for(p in listOf<String?>(null,"","Moments","Avatar")) {
        host.intent=intent(p)
        checkFraction(mapper.forRender(panel,0.75f),0.75f)
    }
    host.intent=intent(NativeChatAlbumSheet.CHAT_PROVIDER)
    checkFraction(mapper.forRender(panel,0.82f),0.82f) // unknown baseline never establishes a match
    checkFraction(mapper.forRender(View(OtherPicker().apply{intent=host.intent}),0.75f),0.75f)
    checkFraction(mapper.forRender(View(Context()),0.75f),0.75f)
    checkFraction(mapper.forRender(panel,0.6f),0.6f)
    check(mapper.forRender(panel,Float.NaN).isNaN())
    host.isFinishing=true;checkFraction(mapper.forRender(panel,0.75f),0.75f)
    host.isFinishing=false;host.isDestroyed=true;checkFraction(mapper.forRender(panel,0.75f),0.75f)
    check(matched==2)
    host.isDestroyed=false
    for ((value,expected) in listOf(-10 to .4f,40 to .4f,50 to .5f,70 to .7f,75 to .75f,90 to .9f,110 to .9f)) {
        selected=value
        mapper.clear()
        checkFraction(mapper.forRender(panel,.75f),expected)
        for (i in 0..100) {
            val t=i/100f
            checkFraction(mapper.forRender(panel,.75f+.25f*t),expected+(1f-expected)*t)
        }
        checkFraction(mapper.forRender(panel,1f),1f)
    }
    println("PASS: native chat picker route, height, fullscreen transitions, recreation and exclusions")
}
KOTLIN
kotlinc "$src" "$tmp"/*.kt -d "$tmp/test.jar"
kotlin -classpath "$tmp/test.jar" com.Johnny.wcx.features.items.chat.TestKt
