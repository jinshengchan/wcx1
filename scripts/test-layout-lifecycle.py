"""Windows offline JVM regression with fake View attachment events."""
import subprocess
import tempfile
from pathlib import Path

scripts = Path(__file__).resolve().parent
root = scripts.parent / "app/src/main/java/com/Johnny/wcx"
lib = next((Path.home() / ".gradle/wrapper/dists").glob("gradle-9.6.1-bin/*/gradle-9.6.1/lib"))
items = root / "features/items"
moments = (items / "moments/DisplayDetails.kt").read_text(encoding="utf8")
fmt = (root / "utils/FormatUtils.kt").read_text(encoding="utf8")
assert "layouts.bind(container)" in moments
assert "layouts.bind(root)" in (items / "beautify/HideMeTabPageItems.kt").read_text(encoding="utf8")
assert "setOf(3220L, 3240L)" in (items / "chat/AutoEnableNoCompressOnSendMedia.kt").read_text(encoding="utf8")

dex = (items / "scripting_python/services/PythonDexHostImpl.kt").read_text(encoding="utf8")
pool = dex[dex.index("val executor = ThreadPoolExecutor"):dex.rindex("    }")]

with tempfile.TemporaryDirectory() as work:
    Path(work, "View.kt").write_text("""package android.view
class ViewTreeObserver {
 fun interface OnGlobalLayoutListener { fun onGlobalLayout() }
 val callbacks=mutableListOf<OnGlobalLayoutListener>()
 val isAlive=true
 fun addOnGlobalLayoutListener(l:OnGlobalLayoutListener){ callbacks.add(l) }
 fun removeOnGlobalLayoutListener(l:OnGlobalLayoutListener){ callbacks.remove(l) }
}
class View(var isAttachedToWindow:Boolean) {
 interface OnAttachStateChangeListener {
  fun onViewAttachedToWindow(v:View)
  fun onViewDetachedFromWindow(v:View)
 }
 var viewTreeObserver=ViewTreeObserver()
 val listeners=mutableListOf<OnAttachStateChangeListener>()
 fun addOnAttachStateChangeListener(l:OnAttachStateChangeListener){listeners.add(l)}
}""")
    start = fmt.index("fun formatEpoch(epochMs: Long, pattern")
    Path(work, "Check.kt").write_text("""import android.view.*
import java.util.concurrent.*
import com.Johnny.wcx.utils.AttachedLayoutListener
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
""" + fmt[start:fmt.index("\n}",start)+2] + """
""" + next(line for line in moments.splitlines() if "const val DEFAULT_TIME_FORMAT" in line) + """
""" + moments[moments.index("private fun formatMomentTime"):moments.index("private fun processItemView")] + """
fun main(){
 """ + pool + """
 check(executor.corePoolSize==0 && executor.maximumPoolSize==1 && executor.getKeepAliveTime(TimeUnit.SECONDS)==30L)
 executor.setKeepAliveTime(50L,TimeUnit.MILLISECONDS)
 val order=mutableListOf<Int>()
 List(100){i->executor.submit{order.add(i)}}.forEach{it.get()}
 check(order==(0 until 100).toList())
 for(i in 1..100){if(executor.poolSize==0) break; Thread.sleep(10)}
 check(executor.poolSize==0 && executor.submit<Int>{42}.get()==42)
 executor.shutdown()
 println("PASS serial Dex queries, accelerated idle retirement and restart")
 for(attached in listOf(true,false)){
  val v=View(attached)
  val feature=AttachedLayoutListener()
  var scans=0
  repeat(4){feature.bind(v){scans++}}
  val listener=v.listeners.single()
  if(!attached) listener.onViewAttachedToWindow(v)
  repeat(100){
   v.viewTreeObserver.callbacks.single().onGlobalLayout()
   listener.onViewDetachedFromWindow(v)
   check(v.viewTreeObserver.callbacks.isEmpty())
   v.viewTreeObserver=ViewTreeObserver()
   listener.onViewAttachedToWindow(v)
  }
  check(scans==100)
 }
 check(runCatching{formatEpoch(0L,"invalid")}.isFailure)
 check(formatMomentTime(0L,"invalid")=="1970-01-01 08:00:00")
 check(formatMomentTime(0L,"HH:mm")=="08:00")
 println("PASS layout, reattach, invalid legacy format and custom format")
}""",encoding="utf8")
    subprocess.run(["java","-cp",str(lib / "*"),"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                    "-no-stdlib","-no-reflect","-classpath",str(lib / "kotlin-stdlib-2.3.21.jar"),
                    "-d","test.jar","View.kt","Check.kt",root / "utils/AttachedLayoutListener.kt",
                    items / "chat/NativeChatOriginalDefault.kt",scripts / "test-native-chat-original-default.kt"],
                   cwd=work,check=True)
    for main in ["CheckKt","com.Johnny.wcx.features.items.chat.Test_native_chat_original_defaultKt"]:
        subprocess.run(["java","-cp",str(lib / "*")+";test.jar",main],cwd=work,check=True)
