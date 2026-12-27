"""Offline JVM harness. Android, network and feature registrations are fakes."""
from pathlib import Path
import subprocess
import tempfile

src = Path(__file__).resolve().parents[1] / "app/src/main/java"
wcx = src / "com/Johnny/wcx/features"
py = wcx / "items/scripting_python"
lib = next((Path.home() / ".gradle/wrapper/dists").glob("gradle-9.6.1-bin/*/gradle-9.6.1/lib"))
dex = (src / "h/Hchat/dexkit/DexFeaturePack.kt").read_text(encoding="utf8")
boot = (wcx / "hchat/HchatScriptBootstrap.kt").read_text(encoding="utf8")
api = (src / "h/Hchat/hooks/api/runtime/WeChatTaskApi.kt").read_text(encoding="utf8")


def part(text, start, end):
    pos = text.index(start)
    return text[pos:text.index(end, pos)]


with tempfile.TemporaryDirectory() as work:
    def write(name, code):
        Path(work, name + ".kt").write_text(code, encoding="utf8")

    write("Android", """package android.os
class Looper { companion object { fun myLooper():Looper?=null; fun getMainLooper()=Looper() } }
class Handler(l:Looper) {
 fun post(r:Runnable):Boolean { r.run(); return true }
 fun removeCallbacks(r:Runnable){}
}""")
    write("Runtime", """package com.Johnny.wcx.features.items.scripting_python.runtime
object PythonRuntimeLimits { const val TASK_DRAIN_TIMEOUT_MS=500L }
object PythonRuntimeLoader { fun withLookupClassLoader(f:()->Any?)=f() }""")
    write("Log", """package com.Johnny.wcx.utils
object WeLogger { fun w(a:String,b:String){}; fun i(a:String,b:String){}; fun e(a:String,b:String,t:Throwable){} }""")
    write("Check", """import java.util.concurrent.*
import java.util.concurrent.atomic.*
import com.Johnny.wcx.features.items.scripting_python.plugin.PythonPluginScope
import com.Johnny.wcx.features.items.scripting_python.services.PythonTaskHostImpl
import com.Johnny.wcx.utils.WeLogger
const val TAG="test"
val gate=CountDownLatch(1)
val calls=AtomicInteger()
val refreshing=AtomicBoolean()
fun fetchAndApply(){ calls.incrementAndGet(); gate.await() }
""" + part(dex,"fun refresh()", "private fun fetchAndApply") + """
val delayedTasks=ConcurrentHashMap<String,Runnable>()
val lastRunTimes=ConcurrentHashMap<String,Long>()
object mainHandler { val jobs=mutableListOf<Runnable>(); fun postDelayed(r:Runnable,d:Long)=jobs.add(r) }
fun cancel(k:String){ delayedTasks.remove(k) }
fun safeRun(r:Runnable)=r.run()
object TextUtils { fun isEmpty(s:String?)=s.isNullOrEmpty() }
""" + part(api,"fun runOnMainDelayed(key:", "/**") + part(api,"fun runThrottled", "fun cancel(") + """
object DexInstallScheduler {
 fun markDexBridgeReady(){}; fun ensureWarmupReady(){}; fun retryAllPending(){}
 fun pendingCount()=0; fun snapshot()=emptyList<String>(); fun readyLevelName()="OK"
}
class FeatureContext
val counts=mutableMapOf<String,Int>()
open class Feature {
 fun name()=javaClass.simpleName
 fun isEnabled(c:FeatureContext)=true
 fun onInit(c:FeatureContext){}
 fun install(c:FeatureContext){
   val n=counts.merge(name(),1,Int::plus)
   if(this is ScriptPluginFeature && n==1) error("retry")
 }
}
class WechatApiFeature:Feature()
class ScriptPluginFeature:Feature()
class ProtobufPacketFeature:Feature()
class FakeVoiceDurationFeature:Feature()
var checks=0
object Boot {
 fun createContext()=FeatureContext()
 fun scheduleReadyWatchdog(){checks++}
""" + part(boot,"private var installed", "/**") + """
var status=""
""" + part(boot,"fun reinitializeFully()", "private fun createContext") + part(boot,"fun install()", "scheduleReadyWatchdog()") + """
 scheduleReadyWatchdog()
 }.getOrThrow()
 }
}
fun main(){
 repeat(20){ Boot.reinitializeFully() }
 check(counts.size==4 && counts.values.sum()==5 && counts["ScriptPluginFeature"]==2 && checks==1)
 repeat(100){ refresh() }
 gate.countDown()
 fun drain(){ repeat(500){ if(!refreshing.get()) return; Thread.sleep(5) }; error("timeout") }
 drain(); check(calls.get()==1); refresh(); drain(); check(calls.get()==2)
 var ran=0
 repeat(10){runOnMainDelayed("k",1,Runnable{ran++})}
 mainHandler.jobs.forEach{it.run()}; check(ran==1)
 val hits=AtomicInteger()
 (1..32).map{Thread{runThrottled("t",60000,Runnable{hits.incrementAndGet()})}.apply{start()}}.forEach{it.join()}
 check(hits.get()==1)
 val scope=PythonPluginScope("local")
 val host=PythonTaskHostImpl(scope)
 val pending=scope.javaClass.getDeclaredField("cleanup").apply{isAccessible=true}.get(scope) as List<*>
 repeat(200){ check(host.main{it}.awaitResult()==it);check(host.spawn{it}.awaitResult()==it) }
 check(pending.isEmpty())
 val entered=CountDownLatch(8)
 val block=CountDownLatch(1)
 val jobs=List(8){host.spawn{entered.countDown();block.await()}}
 check(entered.await(3,TimeUnit.SECONDS))
 check(runCatching{host.spawn{0}}.exceptionOrNull() is RejectedExecutionException)
 check(pending.size==8 && scope.close().isEmpty() && jobs.all{it.isDone()})
 check(runCatching{host.spawn{0}}.isFailure)
 println("PASS bootstrap retry, refresh, delayed replacement, throttle, cleanup, saturation, close")
}""")
    files = [py / "plugin/PythonPluginScope.kt", py / "services/PythonTaskHostImpl.kt",
             src / "dev/ujhhgtg/wekit/python/api/PythonTaskHost.kt", *Path(work).glob("*.kt")]
    subprocess.run(["java", "-cp", str(lib / "*"), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                    "-no-stdlib", "-no-reflect", "-classpath", str(lib / "kotlin-stdlib-2.3.21.jar"),
                    "-d", "test.jar", *files], cwd=work, check=True)
    subprocess.run(["java", "-cp", str(lib / "*") + ";test.jar", "CheckKt"], cwd=work, check=True, timeout=20)
