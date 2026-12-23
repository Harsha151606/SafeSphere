package com.safesphere.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import java.text.DateFormat
import java.util.*

val Ink=Color(0xff112f38)
val Pine=Color(0xff00695f)
val Muted=Color(0xff50676d)
val Mist=Color(0xfff2f7f6)
val Mint=Color(0xffd1f2e8)
val Coral=Color(0xffc82d40)
val Peach=Color(0xffffe4e5)
val Gold=Color(0xff835300)
val Round=RoundedCornerShape(22.dp)
fun stamp(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(time))
fun Point.label() = String.format(Locale.US,"%.5f, %.5f",latitude,longitude) + (accuracy?.let { " ±${it.toInt()} m" } ?: "")
fun String.nice()=replace('_',' ').lowercase().replaceFirstChar { it.uppercase() }

@Composable fun SafeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme=lightColorScheme(primary=Pine,background=Mist,onBackground=Ink,
        secondaryContainer=Mint,onSecondaryContainer=Pine,surface=Color.White,onSurface=Ink,
        onSurfaceVariant=Muted,error=Coral,surfaceContainer=Color.White),content=content)
}
@Composable fun Brand() {
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Image(painterResource(R.drawable.shield),null,Modifier.size(34.dp))
        Text("SafeSphere",fontSize=23.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=(-0.7).sp)
    }
}
@Composable fun Splash() {
    Column(Modifier.fillMaxSize().background(Mist),horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.Center) {
        Image(painterResource(R.drawable.shield),null,Modifier.size(82.dp))
        Text("SafeSphere",color=Ink,fontWeight=FontWeight.Bold,fontSize=32.sp)
    }
}
@Composable fun Navigation(page:String,count:Int,go:(String)->Unit) {
    val items=listOf("Home" to Icons.Rounded.Home,"Contacts" to Icons.Rounded.People,
        "Timer" to Icons.Rounded.Timer,"History" to Icons.Rounded.History,"Settings" to Icons.Rounded.Tune)
    NavigationBar(containerColor=Color.White) {
        items.forEach { (name,icon) ->
            NavigationBarItem(page==name,{go(name)},icon={
                BadgedBox(badge={ if(name=="Home" && count>0) Badge { Text("$count") } }) {
                    Icon(icon,null)
                }
            },label={ Text(name,maxLines=1,fontSize=11.sp) })
        }
    }
}
@Composable fun Page(title:String="",subtitle:String="",back:(()->Unit)?=null,content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=14.dp),
        verticalArrangement=Arrangement.spacedBy(14.dp)) {
        if(title.isNotEmpty()) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                if (back!=null) IconButton(onClick=back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack,"Back") }
                Text(title,fontSize=28.sp,lineHeight=34.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=(-0.7).sp)
            }
            if (subtitle.isNotBlank()) Note(subtitle)
        }
        content()
        Spacer(Modifier.height(12.dp))
    }
}
@Composable fun Panel(color:Color=Color.White,content:@Composable ColumnScope.()->Unit) {
    Surface(shape=Round,color=color,modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(17.dp),verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
    }
}
@Composable fun Heading(text:String) { Text(text,fontSize=18.sp,fontWeight=FontWeight.Bold,lineHeight=23.sp) }
@Composable fun Note(text:String,color:Color=Muted) { Text(text,fontSize=14.sp,lineHeight=20.sp,color=color) }
@Composable fun Tag(text:String,color:Color=Pine,bg:Color=Mint) {
    Text(text,Modifier.background(bg,RoundedCornerShape(12.dp)).padding(horizontal=10.dp,vertical=5.dp),
        color=color,fontSize=12.sp,fontWeight=FontWeight.Bold,lineHeight=17.sp)
}
@Composable fun Line(icon:ImageVector,title:String,info:String,onClick:(()->Unit)?=null) {
    Row(Modifier.fillMaxWidth().then(if (onClick!=null) Modifier.clickable(onClick=onClick) else Modifier)
        .heightIn(min=54.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(43.dp).background(Mint,CircleShape),contentAlignment=Alignment.Center) {
            Icon(icon,null,tint=Pine,modifier=Modifier.size(23.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
            if (info.isNotBlank()) Note(info)
        }
        if (onClick!=null) Icon(Icons.Rounded.ChevronRight,null,tint=Muted)
    }
}
@Composable fun Action(text:String,enabled:Boolean=true,danger:Boolean=false,doIt:()->Unit) {
    Button(onClick=doIt,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),
        shape=RoundedCornerShape(16.dp),colors=ButtonDefaults.buttonColors(containerColor=if(danger) Coral else Pine)) {
        Text(text,fontSize=16.sp,fontWeight=FontWeight.SemiBold)
    }
}
@Composable fun Field(label:String,value:String,keyboard:KeyboardType=KeyboardType.Text,hidden:Boolean=false,edit:(String)->Unit) {
    OutlinedTextField(value,edit,label={ Text(label) },modifier=Modifier.fillMaxWidth(),singleLine=true,
        shape=RoundedCornerShape(14.dp),keyboardOptions=KeyboardOptions(keyboardType=keyboard),
        visualTransformation=if(hidden) PasswordVisualTransformation() else VisualTransformation.None)
}
@Composable fun Confirm(title:String,note:String,positive:String,cancel:()->Unit,accept:()->Unit) {
    AlertDialog(onDismissRequest=cancel,title={ Heading(title) },text={ Note(note) },
        confirmButton={ TextButton(onClick=accept) { Text(positive) } },
        dismissButton={ TextButton(onClick=cancel) { Text("Go back") } })
}
@Composable fun EventRow(a:Summary,show:(String)->Unit) {
    Line(if(a.kind=="SOS") Icons.Rounded.Emergency else Icons.Rounded.Timer,
        (if(a.kind=="SOS") "SOS" else "Missed check-in")+" · "+a.state.nice(),stamp(a.occurredAt)) { show(a.id) }
}
