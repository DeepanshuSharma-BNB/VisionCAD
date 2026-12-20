package dev.visioncad

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import java.text.DateFormat
import java.util.*
import kotlin.math.*

@Composable internal fun VisionApp(app:MainActivity) {
    MaterialTheme(colorScheme=Colors) {
        Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding().imePadding(),contentAlignment=Alignment.TopCenter) {
            val stream=app.live
            val result=app.model
            val processing=app.phase
            when {
                processing!=null -> {
                    BackHandler { app.cancelTask() }
                    Column(Modifier.widthIn(max=530.dp).padding(24.dp).align(Alignment.Center).verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(20.dp)) {
                        Illustration()
                        Label("ON-DEVICE PROCESSING")
                        Heading(processing)
                        LinearProgressIndicator(progress={ app.fraction },modifier=Modifier.fillMaxWidth(),color=Sea,trackColor=Border)
                        TextButton(onClick=app::cancelTask) { Text("Cancel") }
                    }
                }
                stream!=null -> Capture(app,stream)
                result!=null -> key(result) { Result(app,result) }
                else -> Start(app)
            }
        }
    }
}

@Composable private fun Page(content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.widthIn(max=530.dp).fillMaxHeight().fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(start=20.dp,end=20.dp,top=10.dp,bottom=22.dp),
        verticalArrangement=Arrangement.spacedBy(13.dp),content=content)
}

@Composable private fun Start(app:MainActivity) {
    var help by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Project?>(null) }
    Page {
        Brand { TextButton(onClick={ help=true }) { Text("Scan guide",color=Muted) } }
        if(app.pending.isNotEmpty()) {
            Image(app.pending.last().asImageBitmap(),"Last captured frame",Modifier.size(120.dp).clip(Rim))
            Heading("Resume your scan")
            Hint(app.status)
            Action("Process "+app.pending.size+" views",Modifier.fillMaxWidth(),primary=true) { app.process() }
            TextButton(onClick={ app.pending=emptyList(); app.status=null }) { Text("Discard views") }
        } else {
            Illustration()
            Spacer(Modifier.height(1.dp))
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Heading("New scan")
                Spacer(Modifier.weight(1f))
                Label("V1.0",Muted)
            }
            Status(app.linked && app.ready,when {
                app.busy -> "Waiting for Meta AI"
                app.linked && app.ready -> "Glasses connected"
                app.linked -> "Linked · Waiting for glasses"
                else -> "Glasses not linked"
            })
            Hint(app.status)
            Action(when {
                app.busy -> "Connecting…"
                app.denied -> "Nearby device settings"
                app.linked -> "Open preview"
                else -> "Connect glasses"
            },Modifier.fillMaxWidth(),!app.busy,true) { app.connect() }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Action("Import photos",Modifier.weight(1f),!app.busy) { app.pick() }
                Action("Try example",Modifier.weight(1f),!app.busy) { app.process(example=true) }
            }
            Sub("Move slowly sideways around a still object, or select up to 24 overlapping photos in order.")
            HorizontalDivider(color=Border,modifier=Modifier.padding(vertical=4.dp))
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Label("SAVED SCANS")
                Spacer(Modifier.weight(1f))
                Label(app.local.size.toString().padStart(2,'0'),Muted)
            }
            if(app.local.isEmpty()) Sub("Scans you save stay on this phone.")
            for(project in app.local) {
                Row(Modifier.fillMaxWidth().clip(Rim).background(Panel).clickable(enabled=!app.busy) { app.open(project) }
                    .padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                    Image(project.thumbnail.asImageBitmap(),"Scan thumbnail",Modifier.size(58.dp).clip(RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(project.time)),color=Paper)
                        Sub(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(project.time)))
                    }
                    TextButton(onClick={remove=project}) { Text("Delete",color=Muted) }
                }
            }
        }
    }
    if(help) AlertDialog(onDismissRequest={help=false},title={Heading("Scan guide")},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(13.dp)) {
                Label("01    PAIR")
                Sub("Pair your Ray-Ban Meta glasses in Meta AI and enable Developer Mode. Connect here and approve camera access.")
                Label("02    CAPTURE")
                Sub("Use soft light and a matte subject with texture. Keep it still. Walk a short arc from one side to the other, keeping the subject in the square. Aim for 8–16 views.")
                Label("03    INSPECT")
                Sub("The model covers what the middle view sees. A single photo, weak overlap or turning in place can produce an AI depth estimate. Hidden sides are missing.")
                Label("04    EXPORT")
                Sub("Set a known distance for approximate scale. Export ZIP includes the middle photo, OBJ, STL, PLY and a depth preview. Treat exports as private.")
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Sub("High quality stream",Paper,Modifier.weight(1f))
                    Switch(checked=app.hd,onCheckedChange=app::changeQuality)
                }
                Sub("Switch off for Standard quality on weaker connections.")
                if(app.linked) TextButton(onClick={ help=false; app.connect(true) },enabled=!app.busy) { Text("Unlink VisionCAD") }
            }
        },confirmButton={TextButton(onClick={help=false}) { Text("Done") }})
    remove?.let { project ->
        AlertDialog(onDismissRequest={remove=null},title={Text("Delete saved scan?")},
            text={Text("This deletes the local scan. Exports in Downloads are kept.")},
            confirmButton={TextButton(onClick={app.delete(project); remove=null}) { Text("Delete") }},
            dismissButton={TextButton(onClick={remove=null}) { Text("Cancel") }})
    }
}

@Composable private fun Capture(app:MainActivity,stream:Glasses) {
    fun leave()=stream.close(if(stream.images.isEmpty()) null else "Capture stopped.")
    BackHandler { leave() }
    Page {
        Brand { TextButton(onClick=::leave) { Text("Close",color=Muted) } }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Label(if(stream.capturing) "SCANNING" else if(stream.image==null) "STARTING" else "LIVE")
            Label(if(app.hd) "HD  /  1:1" else "SD  /  1:1",Muted)
        }
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(Rim).background(Panel),contentAlignment=Alignment.Center) {
            val view=stream.image
            if(view==null) CircularProgressIndicator() else {
                Image(view.asImageBitmap(),"Glasses camera",Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    val w=size.width
                    for(i in 1..2) {
                        drawLine(Color.White.copy(alpha=.28f),Offset(w*i/3,0f),Offset(w*i/3,w))
                        drawLine(Color.White.copy(alpha=.28f),Offset(0f,w*i/3),Offset(w,w*i/3))
                    }
                    drawCircle(Sea,w*.017f,style=Stroke(2.dp.toPx()))
                    drawCircle(Color.White,w*.004f)
                }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            repeat(LIMIT) { i ->
                Spacer(Modifier.weight(1f).height(6.dp).background(if(i<stream.images.size) Sea else Border,Rim))
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Label(stream.images.size.toString()+" / $LIMIT VIEWS",modifier=Modifier.testTag("count"))
            Label("AIM FOR 8–16",Muted)
        }
        Sub(stream.guidance,Paper,Modifier.heightIn(min=41.dp))
        if(!stream.capturing) {
            Action("Start scan",Modifier.fillMaxWidth(),stream.image!=null,true) { stream.record() }
        } else {
            Action("Finish scan",Modifier.fillMaxWidth(),stream.images.isNotEmpty(),true) { app.finishCapture(stream) }
        }
        Sub("Walk sideways slowly. Keep the subject in frame and the background still.")
    }
}

@Composable private fun Result(app:MainActivity,scan:Surface) {
    var mode by remember { mutableStateOf(Mode.Texture) }
    var reset by remember { mutableIntStateOf(0) }
    var measuring by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    fun back() {
        when {
            app.exporting -> Unit
            measuring -> measuring=false
            app.saved -> app.home()
            else -> leaving=true
        }
    }
    BackHandler { back() }
    Page {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Heading(if(measuring) "Reference scale" else scan.kind)
            Spacer(Modifier.weight(1f))
            TextButton(onClick=::back,enabled=!app.exporting) { Text(if(measuring) "Cancel" else "Home") }
        }
        if(measuring) {
            Calibration(scan,app.scale) {
                app.scale=it
                app.saved=false
                app.status=null
                measuring=false
            }
        } else {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Label((if(scan.sample) "SAMPLE   /   " else "")+scan.geometry.views+" OF "+scan.captured+" VIEWS")
                Label(if(app.scale==null) "RELATIVE" else "SCALED · MM",if(app.scale==null) Muted else Honey)
            }
            AndroidView(factory={ Viewer(it,scan) },modifier=Modifier.fillMaxWidth().aspectRatio(1f).testTag("viewer"),
                update={ it.configure(mode,reset) })
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(Panel).padding(4.dp)) {
                Mode.entries.forEach { option ->
                    val selected=option==mode
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if(selected) Sea else Panel)
                        .clickable { mode=option }.heightIn(min=42.dp),contentAlignment=Alignment.Center) {
                        Text(option.label,fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=if(selected) Ink else Muted)
                    }
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Sub(if(mode==Mode.Depth) "Nearer areas are brighter." else "Drag to rotate · Pinch to zoom",Muted,Modifier.weight(1f))
                TextButton(onClick={reset++}) { Text("Reset view") }
            }
            if(!scan.multi) {
                Hint(if(scan.captured==1) "Single photo. This is an estimated surface. Capture overlapping views for triangulation."
                    else "Not enough parallax or reliable matches. Showing AI depth only. Try moving sideways more slowly.")
            } else {
                Label(scan.geometry.anchors.size.toString()+" MATCHES   /   "+COUNT+" SURFACE POINTS",modifier=Modifier.testTag("landmarks"))
            }
            if(!app.status.isNullOrBlank()) Sub(app.status.orEmpty(),Sea,Modifier.testTag("notice"))
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Action(if(app.saved) "Saved" else "Save scan",Modifier.weight(1f),!app.saved && !app.exporting) { app.save(false) }
                Action(if(app.exporting) "Writing…" else "Export ZIP",Modifier.weight(1f),!app.exporting,true) { app.save(true) }
            }
            Action(if(app.scale==null) "Set known distance" else "Measure or adjust scale",Modifier.fillMaxWidth(),!app.exporting) { measuring=true }
            Sub("Only the visible surface is reconstructed. "+(if(scan.ai) "AI estimates missing depth. " else "Gaps are interpolated. ")+
                "The ZIP includes the reference photo, OBJ, PLY, open STL and a depth preview. Dimensions are approximate.")
        }
    }
    if(leaving) AlertDialog(onDismissRequest={leaving=false},title={Text("Leave without saving?")},
        text={ Text("The unsaved scan will close. Your exported files stay in Downloads.") },
        confirmButton={TextButton(onClick={app.home()}) { Text("Discard") }},
        dismissButton={TextButton(onClick={leaving=false}) { Text("Keep editing") }})
}

@Composable private fun Calibration(scan:Surface,scale:Double?,apply:(Double?)->Unit) {
    var start by remember { mutableIntStateOf(-1) }
    var end by remember { mutableIntStateOf(-1) }
    var value by remember { mutableStateOf("") }
    val dist=if(start>=0 && end>=0) scan.distance(start,end) else 0.0
    val known=value.replace(',','.').toDoubleOrNull()?.takeIf { it in .001..1e7 }
    Sub("Tap two points on a known edge in the photo. Enter its real length in millimetres. A third tap starts over.")
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(Rim)) {
        Image(scan.reference.asImageBitmap(),"Reference photo",Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().testTag("ruler").pointerInput(scan) {
            detectTapGestures { point ->
                fun node(x:Float,w:Int)=((GRID-1)*x/w).roundToInt().coerceIn(0,GRID-1)
                val id=node(point.x,size.width)+GRID*node(point.y,size.height)
                if(start<0 || end>=0) { start=id; end=-1 } else end=id
            }
        }) {
            fun uv(i:Int)=Offset((i%GRID)*size.width/(GRID-1),(i/GRID)*size.height/(GRID-1))
            if(end>=0) {
                drawLine(Ink,uv(start),uv(end),4.dp.toPx())
                drawLine(Sea,uv(start),uv(end),2.dp.toPx())
            }
            for(i in listOf(start,end)) if(i>=0) {
                drawCircle(Ink,8.dp.toPx(),uv(i))
                drawCircle(Sea,6.dp.toPx(),uv(i))
                drawCircle(Ink,2.dp.toPx(),uv(i))
            }
        }
    }
    if(dist>0 && scale!=null) Heading(String.format(Locale.getDefault(),"≈ %.2f mm",dist*scale))
    Label(when {
        start<0 -> "SELECT START POINT"
        end<0 -> "SELECT END POINT"
        dist<.01 -> "CHOOSE POINTS FURTHER APART"
        else -> "TWO POINTS SELECTED"
    })
    OutlinedTextField(value=value,onValueChange={ value=it.take(14) },singleLine=true,
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),label={Text("Known length (mm)")},
        modifier=Modifier.fillMaxWidth().testTag("length"))
    Action("Apply scale",Modifier.fillMaxWidth(),known!=null && dist>=.01,true) { apply(known!!/dist) }
    if(scale!=null) TextButton(onClick={apply(null)}) { Text("Remove scale") }
    Sub("Scaling applies one factor to the whole model. Check critical dimensions with a real measuring tool.")
}
