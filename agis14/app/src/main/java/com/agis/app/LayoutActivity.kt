package com.agis.app

import android.app.*
import android.graphics.*
import android.os.Bundle
import android.provider.MediaStore
import android.content.ContentValues
import android.view.*
import android.widget.*
import kotlin.math.min

class LayoutActivity:Activity(){
    private lateinit var page:LayoutPage
    private val items=mutableListOf<LayoutItem>()
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(0xffe8edf1.toInt())}
        val bar=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setBackgroundColor(0xff172b40.toInt())}
        bar.addView(TextView(this).apply{text="aGIS / Layout";textSize=18f;setTextColor(-1);setPadding(12,12,12,12)},LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(TextView(this).apply{text="Export PNG";setTextColor(-1);setPadding(12,12,12,12);setOnClickListener{export()}})
        root.addView(bar)
        val sc=HorizontalScrollView(this);val tools=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        listOf("Map Frame","Legend","North Arrow","Scale Bar","Text","Table").forEach{t->tools.addView(Button(this).apply{text=t;setOnClickListener{items.add(LayoutItem(t));page.invalidate()}})}
        sc.addView(tools);root.addView(sc);page=LayoutPage(this,items);root.addView(page,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        items.addAll(listOf(LayoutItem("Map Frame"),LayoutItem("Legend"),LayoutItem("North Arrow"),LayoutItem("Scale Bar")))
    }
    private fun export(){val b=page.exportBitmap();val u=contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{put(MediaStore.Images.Media.DISPLAY_NAME,"aGIS_layout.png");put(MediaStore.Images.Media.MIME_TYPE,"image/png")})?:return;contentResolver.openOutputStream(u)?.use{b.compress(Bitmap.CompressFormat.PNG,100,it)};Toast.makeText(this,"Layout saved to Pictures",Toast.LENGTH_LONG).show()}
}
data class LayoutItem(val type:String,var x:Float=70f,var y:Float=80f,var w:Float=260f,var h:Float=150f)
class LayoutPage(c:android.content.Context,val items:MutableList<LayoutItem>):View(c){
    private var s=1f;private var dx=0f;private var dy=0f;private var selected:LayoutItem?=null;private var lx=0f;private var ly=0f
    private val txt=Paint(3).apply{color=Color.BLACK;textSize=22f}
    override fun onDraw(c:Canvas){c.drawColor(0xffd9dfe4.toInt());s=min(width/900f,height/700f).coerceAtLeast(.1f);dx=(width-900*s)/2;dy=(height-700*s)/2;c.save();c.translate(dx,dy);c.scale(s,s);c.drawColor(Color.WHITE)
        items.forEach{e->val p=Paint(3).apply{color=0xff315879.toInt();style=Paint.Style.STROKE;strokeWidth=2f};when(e.type){
            "Map Frame"->{c.drawRect(e.x,e.y,e.x+e.w,e.y+e.h,p);c.drawText("Map frame",e.x+8,e.y+24,txt);for(i in 1..8)c.drawLine(e.x+i*e.w/9,e.y,e.x+i*e.w/9,e.y+e.h,p)}
            "North Arrow"->{c.drawText("N",e.x+e.w/2,e.y+20,txt);c.drawLine(e.x+e.w/2,e.y+30,e.x+e.w/2,e.y+e.h,p)}
            "Scale Bar"->{c.drawRect(e.x,e.y,e.x+e.w,e.y+18,p);c.drawText("0      1      2      3      4 km",e.x,e.y+45,txt)}
            "Legend"->{c.drawRect(e.x,e.y,e.x+e.w,e.y+e.h,p);c.drawText("Legend",e.x+8,e.y+25,txt);repeat(3){c.drawText("Layer class ${it+1}",e.x+10,e.y+60+it*28,txt)}}
            else->{c.drawRect(e.x,e.y,e.x+e.w,e.y+e.h,p);c.drawText(e.type,e.x+8,e.y+25,txt)}
        }};c.restore()}
    fun exportBitmap():Bitmap{val b=Bitmap.createBitmap(900,700,Bitmap.Config.ARGB_8888);val c=Canvas(b);c.drawColor(Color.WHITE);items.forEach{e->c.drawRect(e.x,e.y,e.x+e.w,e.y+e.h,Paint(3).apply{color=0xff315879.toInt();style=Paint.Style.STROKE;strokeWidth=2f});c.drawText(e.type,e.x+8,e.y+24,txt)};return b}
    override fun onTouchEvent(e:MotionEvent):Boolean{val x=(e.x-dx)/s;val y=(e.y-dy)/s;when(e.action){MotionEvent.ACTION_DOWN->{lx=x;ly=y;selected=items.lastOrNull{x in it.x..it.x+it.w&&y in it.y..it.y+it.h};return true};MotionEvent.ACTION_MOVE->{selected?.let{it.x+=x-lx;it.y+=y-ly;lx=x;ly=y;invalidate()};return true};MotionEvent.ACTION_UP->{selected=null;return true}};return true}
}
