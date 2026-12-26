package app.katmobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.SSLException

internal data class OfficialRelease(val version:String,val apk:String?, val digest:String?=null, val notes:String="")
internal class HttpRefusal(val code:Int):Exception("GitHub returned HTTP $code")

/** Why GitHub gave no answer: in words for the window, and as a fixed phrase for a bug report ([reportErrors]). */
internal enum class UpdateTrouble(val event:String,val message:String) {
    OFFLINE("Update check: no connection","GitHub could not be reached. Check this phone’s internet connection, and a private DNS, VPN or ad blocker if you use one."),
    SLOW("Update check: no answer in time","GitHub did not answer in time. Try again in a moment."),
    INSECURE("Update check: no secure connection","The secure connection to GitHub failed. Check this phone’s date and time."),
    REFUSED("Update check: refused","GitHub refused to answer: too many questions came from your network. Try again later."),
    OTHER("Update check: answer not understood","GitHub’s answer could not be read.");
    companion object {
        fun of(e:Throwable):UpdateTrouble=when(e){
            is HttpRefusal -> if(e.code==403 || e.code==429)REFUSED else OTHER
            is SocketTimeoutException -> SLOW
            is SSLException -> INSECURE
            is IOException -> OFFLINE
            else -> OTHER
        }
        /** The words for a failed question to GitHub; null for another kind of failure. */
        fun words(e:Throwable):String?=if(e is IOException || e is HttpRefusal)of(e).message else null
    }
}

internal object UpdateFeed {
    private const val api="https://api.github.com/repos/KaraZajac/KAT-Mobile/releases/latest"
    private val hosts=setOf("api.github.com","github.com","release-assets.githubusercontent.com","objects.githubusercontent.com")
    const val repo="https://github.com/KaraZajac/KAT-Mobile"
    private val stable=Regex("""[0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5}""")
    /** The release notes for the popup: CRLF normalised and KAT's trailing Claude Code attribution dropped. */
    fun cleanNotes(body:String):String=body.replace("\r\n","\n").substringBefore("\n🤖").trim()
    fun newer(candidate:String, installed:String):Boolean {
        val current=installed.substringBefore('-')
        require(stable.matches(candidate) && stable.matches(current))
        val difference=candidate.split('.').map(String::toInt).zip(current.split('.').map(String::toInt)).firstOrNull{it.first!=it.second}
        return difference!=null && difference.first>difference.second
    }
    fun parse(json:String):OfficialRelease {
        val data=JsonParser.parseString(json).asJsonObject
        check(!data["draft"].asBoolean && !data["prerelease"].asBoolean)
        val version=data["tag_name"].asString.removePrefix("v")
        check(stable.matches(version))
        val name="KAT-Mobile-$version.apk"
        val url="$repo/releases/download/v$version/$name"
        val found=data.getAsJsonArray("assets").firstOrNull{it.asJsonObject.let{asset->
            asset["name"].asString==name && asset["browser_download_url"].asString==url
        }}
        val notes=data["body"]?.takeIf{it.isJsonPrimitive}?.asString?.let{cleanNotes(it)}.orEmpty()
        return OfficialRelease(version,url.takeIf{found!=null},found?.asJsonObject?.get("digest")?.takeIf{it.isJsonPrimitive}?.asString,notes)
    }
    /** An answer of GitHub: its code, where it sends to, and the text of a 200. */
    class Answer(val code:Int,val location:String?,val text:String)
    suspend fun fetch():OfficialRelease=withContext(Dispatchers.IO){newest(::ask)}
    /**
     * The newest release: from GitHub's API, and where that gives no answer from its website. The API answers 60 questions an
     * hour for one address, which a mobile carrier shares among many phones; the website has no such limit.
     */
    fun newest(ask:(String)->Answer):OfficialRelease=
        runCatching{ask(api).let{if(it.code!=200)throw HttpRefusal(it.code);parse(it.text)}}.getOrElse{fromWebsite(ask)}
    /** The website sends whoever asks for the latest release to its page. The APK's checksum file says whether the APK is there. */
    fun fromWebsite(ask:(String)->Answer):OfficialRelease {
        val answer=ask("$repo/releases/latest")
        val page=answer.location ?: throw HttpRefusal(answer.code)
        val version=page.removePrefix("$repo/releases/tag/v")
        check(stable.matches(version)){"GitHub’s website names no release"}
        val name="KAT-Mobile-$version.apk"
        val url="$repo/releases/download/v$version/$name"
        val sums=ask("$url.sha256")
        if(sums.code==404)return OfficialRelease(version,null,null,"What is new: $page")
        if(sums.code!=200)throw HttpRefusal(sums.code)
        val digest=checkNotNull(Regex("([0-9a-f]{64}) [ *]"+Regex.escape(name)).matchEntire(sums.text.trim())){"The release gives no checksum"}
        return OfficialRelease(version,url,"sha256:"+digest.groupValues[1],"What is new: $page")
    }
    private fun ask(address:String):Answer {
        var url=URL(address)
        repeat(6){
            check(url.protocol=="https" && url.host in hosts){"Unexpected host"}
            val connection=url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout=8000
                connection.readTimeout=8000
                connection.instanceFollowRedirects=false
                if(url.host=="api.github.com")connection.setRequestProperty("Accept","application/vnd.github+json")
                connection.setRequestProperty("User-Agent","KAT-Mobile/"+BuildConfig.VERSION_NAME)
                val code=connection.responseCode
                val to=connection.getHeaderField("Location")
                // Where the latest release sends to is the answer; a file is wherever GitHub sends a download to.
                if(code !in 300..399 || to==null || address.endsWith("/releases/latest"))
                    return Answer(code,to,if(code==200)connection.inputStream.bufferedReader().use{it.readText()} else "")
                url=URL(url,to)
            } finally {connection.disconnect()}
        }
        error("Too many redirects")
    }
}

@Composable internal fun UpdatePrompt(checkId:Int) {
    val context=LocalContext.current
    val prefs=remember{context.getSharedPreferences("official_updates",Context.MODE_PRIVATE)}
    var release by remember {mutableStateOf<OfficialRelease?>(null)}
    var message by remember {mutableStateOf<String?>(null)}
    var failed by remember {mutableStateOf(false)}
    LaunchedEffect(checkId) {
        val manual=checkId>0
        if(!manual && !prefs.getBoolean("auto",false))return@LaunchedEffect
        val now=System.currentTimeMillis()
        if(!manual && now-prefs.getLong("last_success",0L) in 0 until 6*60*60*1000L)return@LaunchedEffect
        release=null
        failed=false
        message=if(manual)"Checking GitHub…" else null
        try{
            val latest=UpdateFeed.fetch()
            prefs.edit().putLong("last_success",now).apply()
            if(UpdateFeed.newer(latest.version,BuildConfig.VERSION_NAME)){
                release=latest
                message=null
            } else message=if(manual)"You’re up to date. Latest stable release: "+latest.version else null
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            val trouble=UpdateTrouble.of(e)
            Hub.log(trouble.event)
            failed=manual
            message=if(manual)trouble.message else null
        }
    }
    var confirm by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var percent by remember { mutableIntStateOf(0) }
    var readyVersion by androidx.compose.runtime.saveable.rememberSaveable {mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope()
    if(readyVersion!=null){
        val version=readyVersion!!
        fun openInstaller(){
            readyVersion=null
            runCatching{VerifiedApk.install(context,version)}.onFailure{message="Could not open installer: "+it.localizedMessage}
        }
        val permission=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()){
            if(context.packageManager.canRequestPackageInstalls()) openInstaller()
        }
        LaunchedEffect(version){if(context.packageManager.canRequestPackageInstalls()) openInstaller()}
        if(!context.packageManager.canRequestPackageInstalls()) AlertDialog(onDismissRequest={readyVersion=null},title={Text("Ready to install")},
            text={Text("The official APK is verified. Android requires permission for KAT Mobile to open its installer. Allow this source, then return here.")},
            confirmButton={Button(onClick={
                runCatching{permission.launch(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+context.packageName)))}.onFailure{readyVersion=null;message="Could not open Android settings."}
            }){Text("Open Android settings")}},
            dismissButton={TextButton(onClick={readyVersion=null}){Text("Cancel")}})
        return
    }
    val latest=release
    if(latest!=null && (confirm || downloading)){
        AlertDialog(onDismissRequest={if(!downloading)confirm=false},title={Text(if(downloading)"Downloading update" else "Download and install?")},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("KAT Mobile "+BuildConfig.VERSION_NAME+" → "+latest.version)
                if(downloading){ LinearProgressIndicator(modifier=Modifier.fillMaxWidth()); Text("$percent%") }
                else Text("Download the official APK from GitHub and verify its signature before opening the Android installer.")
            }},
            confirmButton={if(!downloading)Button(onClick={
                downloading=true
                scope.launch {
                    try {
                        VerifiedApk.download(context,latest){percent=it}
                        readyVersion=latest.version
                        release=null
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){release=null;message="Update download failed: "+(e.localizedMessage ?: "Try again")}
                    finally{downloading=false;confirm=false}
                }
            }){Text("Yes, download")}},
            dismissButton={if(!downloading)TextButton(onClick={confirm=false}){Text("Cancel")}})
        return
    }
    if(latest!=null || message!=null) AlertDialog(onDismissRequest={release=null;message=null},
        title={Text(if(latest!=null)"Update available" else "KAT Mobile updates")},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Installed · "+BuildConfig.VERSION_NAME)
            if(latest!=null){
                Text("Latest stable · "+latest.version,color=Green)
                if(latest.notes.isNotBlank()){
                    Text("What's new",color=Green)
                    Box(Modifier.heightIn(max=240.dp).verticalScroll(rememberScrollState())){
                        Text(latest.notes,fontSize=13.sp)
                    }
                }
                Text("Install the official GitHub release on this device.")
            } else Text(message.orEmpty())
        }},
        confirmButton={if(latest!=null) Button(onClick={
            if(latest.apk!=null && latest.digest!=null){confirm=true;return@Button}
            val dest=UpdateFeed.repo+"/releases/tag/v"+latest.version
            runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(dest)))}.onSuccess{release=null}.onFailure{release=null;message="No browser available to open GitHub."}
        }){Text(if(latest.apk==null || latest.digest==null)"Open release" else "Get update")} else TextButton(onClick={message=null}){Text("Close")}},
        dismissButton={if(latest!=null)TextButton(onClick={release=null}){Text("Later")}
            // By hand, where the app cannot do it.
            else if(failed)TextButton(onClick={
                runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(UpdateFeed.repo+"/releases/latest")))}
                    .onSuccess{message=null}.onFailure{failed=false;message="No browser available to open GitHub."}
            }){Text("Open releases")}})
}

@Composable internal fun UpdateSettings(check:()->Unit) {
    val context=LocalContext.current
    val prefs=remember{context.getSharedPreferences("official_updates",Context.MODE_PRIVATE)}
    var auto by remember{mutableStateOf(prefs.getBoolean("auto",false))}
    Toggle("Check for updates on startup",auto,true){
        auto=it
        prefs.edit().putBoolean("auto",it).apply()
        if(it)check()
    }
    Text("Checks KaraZajac/KAT-Mobile on GitHub for stable releases.",color=Dim)
    OutlinedButton(onClick=check,modifier=Modifier.fillMaxWidth()){Text("Check for updates")}
}
