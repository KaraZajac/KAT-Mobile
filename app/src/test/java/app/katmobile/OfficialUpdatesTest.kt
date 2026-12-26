package app.katmobile

import org.junit.Assert.*
import org.junit.Test

class OfficialUpdatesTest {
    @Test fun comparesNumberComponents(){
        assertTrue(UpdateFeed.newer("1.43.0","1.42.2"))
        assertTrue(UpdateFeed.newer("1.100.0","1.99.9"))
        assertFalse(UpdateFeed.newer("1.43.0","1.43.0-studio"))
        assertFalse(UpdateFeed.newer("1.42.2","1.43.0"))
    }
    @Test fun restrictsApkToOfficialRelease(){
        val file="KAT-Mobile-1.43.0.apk"
        val url=UpdateFeed.repo+"/releases/download/v1.43.0/"+file
        val json="""{"tag_name":"v1.43.0","draft":false,"prerelease":false,"assets":[{"name":"$file","browser_download_url":"$url"}]}"""
        assertEquals(url,UpdateFeed.parse(json).apk)
        assertNull(UpdateFeed.parse(json.replace("github.com","example.org")).apk)
        assertTrue(runCatching{UpdateFeed.parse(json.replace("false","true"))}.isFailure)
    }

    private val file="KAT-Mobile-1.43.0.apk"
    private val apk=UpdateFeed.repo+"/releases/download/v1.43.0/"+file
    private val sum="ab".repeat(32)
    private fun text(t:String)=UpdateFeed.Answer(200,null,t)
    /** GitHub with these answers, and a 404 for all else; the API refuses, as it does once an address has asked 60 times. */
    private fun gitHub(vararg answers:Pair<String,UpdateFeed.Answer>):(String)->UpdateFeed.Answer={asked->
        answers.toMap()[asked] ?: UpdateFeed.Answer(if("api." in asked)403 else 404,null,"")
    }
    private val page=UpdateFeed.repo+"/releases/latest" to UpdateFeed.Answer(302,UpdateFeed.repo+"/releases/tag/v1.43.0","")
    @Test fun theWebsiteAnswersWhereTheApiRefuses(){
        val release=UpdateFeed.newest(gitHub(page,"$apk.sha256" to text("$sum  $file\n")))
        assertEquals("1.43.0",release.version)
        assertEquals(apk,release.apk)
        assertEquals("sha256:$sum",release.digest)
        assertTrue(release.notes.endsWith("/releases/tag/v1.43.0"))
    }
    @Test fun theApiIsAskedFirst(){
        val json="""{"tag_name":"v1.44.0","draft":false,"prerelease":false,"assets":[],"body":"Notes"}"""
        val release=UpdateFeed.newest{asked->if("api." in asked)text(json) else error("the website was asked too: $asked")}
        assertEquals("1.44.0",release.version)
        assertEquals("Notes",release.notes)
    }
    @Test fun aReleaseWithoutItsApkYet(){
        // Published, and the APK still being built.
        val release=UpdateFeed.newest(gitHub(page))
        assertEquals("1.43.0",release.version)
        assertNull(release.apk)
        assertNull(release.digest)
    }
    @Test fun onlyThisRepositorysPageAndTheApksOwnChecksum(){
        for(to in listOf(null,"https://example.org/releases/tag/v1.43.0",UpdateFeed.repo+"/releases/tag/v1.43.0-rc1",UpdateFeed.repo+"/releases"))
            assertTrue("$to",runCatching{UpdateFeed.newest(gitHub(UpdateFeed.repo+"/releases/latest" to UpdateFeed.Answer(302,to,"")))}.isFailure)
        for(sums in listOf("","$sum  other.apk","${sum.drop(2)}  $file","<html>"))
            assertTrue(sums,runCatching{UpdateFeed.newest(gitHub(page,"$apk.sha256" to text(sums)))}.isFailure)
    }
    @Test fun theReasonIsNamed(){
        assertEquals(UpdateTrouble.REFUSED,UpdateTrouble.of(HttpRefusal(403)))
        assertEquals(UpdateTrouble.REFUSED,UpdateTrouble.of(HttpRefusal(429)))
        assertEquals(UpdateTrouble.OTHER,UpdateTrouble.of(HttpRefusal(500)))
        assertEquals(UpdateTrouble.OFFLINE,UpdateTrouble.of(java.net.UnknownHostException("api.github.com")))
        assertEquals(UpdateTrouble.OFFLINE,UpdateTrouble.of(java.net.ConnectException("refused")))
        assertEquals(UpdateTrouble.SLOW,UpdateTrouble.of(java.net.SocketTimeoutException("timeout")))
        assertEquals(UpdateTrouble.INSECURE,UpdateTrouble.of(javax.net.ssl.SSLHandshakeException("date")))
        assertNull("not GitHub's",UpdateTrouble.words(IllegalStateException("The Flipper went away")))
        // A bug report names it, and nothing of the address.
        assertEquals("Update check: no connection",reportErrors(listOf("12:00:00 "+UpdateTrouble.OFFLINE.event)))
    }
}
