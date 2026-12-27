package com.adguardian

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.VpnService
import android.os.Bundle\nimport android.os.Handler\nimport android.os.Looper
import android.view.View
import android.widget.*
import java.io.BufferedReader
import java.io.InputStreamReader

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var stats: TextView
    private lateinit var mode: RadioGroup
    private lateinit var appsBox: LinearLayout
    private val CREATE_BACKUP = 701
    private val RESTORE_BACKUP = 702
    private val handler = Handler(Looper.getMainLooper())
    private val refreshStats = object : Runnable {
        override fun run() { if (::stats.isInitialized) updateStatus(); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); render() }
    override fun onResume() { super.onResume(); handler.removeCallbacks(refreshStats); handler.post(refreshStats) }
    override fun onPause() { handler.removeCallbacks(refreshStats); super.onPause() }

    private fun render() {
        val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(24,24,24,20); setBackgroundColor(0xFFF4F7F8.toInt()) }
        root.addView(TextView(this).apply { text="AdGuardian";textSize=30f;setTextColor(0xFF075E59.toInt());setTypeface(null,1) })
        root.addView(TextView(this).apply { text="Local DNS Ad & Tracker Protection";textSize=14f;setTextColor(0xFF58666B.toInt()) })
        status=TextView(this).apply { textSize=18f;setTypeface(null,1);setPadding(0,20,0,8) };root.addView(status)
        stats=TextView(this).apply { textSize=14f;setPadding(0,0,0,14) };root.addView(stats)
        root.addView(button("START PROTECTION") { requestVpn() })
        root.addView(button("STOP PROTECTION") { startService(Intent(this,AdVpnService::class.java).setAction(AdVpnService.ACTION_STOP));updateStatus() })
        root.addView(section("Protection scope"))
        mode=RadioGroup(this).apply { orientation=RadioGroup.VERTICAL }
        val global=RadioButton(this).apply{text="Global — all apps";id=View.generateViewId()}
        val individual=RadioButton(this).apply{text="Individual — selected apps only";id=View.generateViewId()}
        mode.addView(global);mode.addView(individual);mode.check(if(Prefs.mode(this)=="individual")individual.id else global.id)
        mode.setOnCheckedChangeListener { _,id -> Prefs.setMode(this,if(id==individual.id)"individual" else "global") }
        root.addView(mode)
        root.addView(section("Choose apps (Individual mode)"))
        val scroll=ScrollView(this);appsBox=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};scroll.addView(appsBox)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));loadApps()
        root.addView(button("MANAGE ALLOW / BLOCK DOMAINS") { manageDomains() })
        root.addView(button("UPDATE BLOCKLIST NOW") { updateBlocklist() })
        root.addView(button("BACKUP SETTINGS") { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE,"adguardian-backup.json"),CREATE_BACKUP) })
        root.addView(button("RESTORE SETTINGS") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),RESTORE_BACKUP) })
        root.addView(TextView(this).apply {
            text="Limitations: DNS-based filtering cannot remove every ad. IPv6 extension headers and app-originated TCP DNS interception are not supported in this build. TCP fallback is used when the upstream UDP DNS response is truncated. Some domains may cause false positives."
            textSize=11f;setTextColor(0xFF58666B.toInt());setPadding(0,10,0,0)
        })
        setContentView(root);updateStatus()
    }

    private fun button(label:String, action:()->Unit)=Button(this).apply{text=label;setOnClickListener{action()}}
    private fun section(label:String)=TextView(this).apply{text=label;textSize=17f;setTypeface(null,1);setPadding(0,16,0,6)}
    private fun loadApps(){
        appsBox.removeAllViews();val selected=Prefs.selected(this).toMutableSet()
        packageManager.getInstalledApplications(0).filter{it.packageName!=packageName&&packageManager.getLaunchIntentForPackage(it.packageName)!=null}
            .sortedBy{packageManager.getApplicationLabel(it).toString().lowercase()}.forEach{info->
                appsBox.addView(CheckBox(this).apply{
                    text="${packageManager.getApplicationLabel(info)}\\n${info.packageName}";textSize=13f;isChecked=selected.contains(info.packageName)
                    setOnCheckedChangeListener{_,checked->if(checked)selected.add(info.packageName)else selected.remove(info.packageName);Prefs.setSelected(this@MainActivity,selected)}
                })
            }
    }
    private fun requestVpn(){val i=VpnService.prepare(this);if(i!=null)startActivityForResult(i,501)else onActivityResult(501,RESULT_OK,null)}
    @Deprecated("Legacy activity result API retained for broad device compatibility")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==501&&resultCode==RESULT_OK){
            if(Prefs.mode(this)=="individual"&&Prefs.selected(this).isEmpty()){Toast.makeText(this,"Select at least one app.",Toast.LENGTH_LONG).show();return}
            startForegroundService(Intent(this,AdVpnService::class.java).setAction(AdVpnService.ACTION_START));Prefs.setEnabled(this,true);updateStatus()
        } else if(resultCode==RESULT_OK&&data?.data!=null&&requestCode==CREATE_BACKUP){
            contentResolver.openOutputStream(data.data!!)?.bufferedWriter()?.use{it.write(BackupManager.export(this))}
            Toast.makeText(this,"Backup exported",Toast.LENGTH_SHORT).show()
        } else if(resultCode==RESULT_OK&&data?.data!=null&&requestCode==RESTORE_BACKUP){
            try {
                val json=contentResolver.openInputStream(data.data!!)!!.bufferedReader().use{it.readText()}
                BackupManager.import(this,json);mode.check(if(Prefs.mode(this)=="individual")mode.getChildAt(1).id else mode.getChildAt(0).id)
                loadApps();Toast.makeText(this,"Backup restored. Restart protection to apply.",Toast.LENGTH_LONG).show()
            } catch(e:Exception){Toast.makeText(this,"Restore failed: ${e.message}",Toast.LENGTH_LONG).show()}
        }
    }
    private fun manageDomains(){
        val options=arrayOf("Add allowed domain","Remove allowed domain","Add blocked domain","Remove blocked domain","View lists")
        AlertDialog.Builder(this).setTitle("Custom domain rules").setItems(options){_,which->
            when(which){0->domainInput(true,true);1->domainInput(true,false);2->domainInput(false,true);3->domainInput(false,false);4->showLists()}
        }.show()
    }
    private fun domainInput(allow:Boolean,add:Boolean){
        val input=EditText(this).apply{hint="example.com"}
        AlertDialog.Builder(this).setTitle((if(add)"Add " else "Remove ")+(if(allow)"allowed" else "blocked")+" domain").setView(input)
            .setPositiveButton("Save"){_,_->
                val d=Blocklist.normalize(input.text.toString())
                if(d==null){Toast.makeText(this,"Invalid domain",Toast.LENGTH_SHORT).show();return@setPositiveButton}
                val set=(if(allow)Prefs.allow(this)else Prefs.block(this)).toMutableSet()
                if(add)set.add(d)else set.remove(d)
                if(allow)Prefs.setAllow(this,set)else Prefs.setBlock(this,set)
                Toast.makeText(this,"Domain rule saved",Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel",null).show()
    }
    private fun showLists(){
        val text="ALLOW:\\n"+Prefs.allow(this).sorted().joinToString("\\n")+"\\n\\nBLOCK:\\n"+Prefs.block(this).sorted().joinToString("\\n")
        AlertDialog.Builder(this).setTitle("Custom rules").setMessage(text.ifBlank{"No custom rules"}).setPositiveButton("OK",null).show()
    }
    private fun updateBlocklist(){
        Toast.makeText(this,"Updating blocklist…",Toast.LENGTH_SHORT).show()
        Thread{
            val ok=BlocklistUpdater.updateIfDue(this,true)
            runOnUiThread{Toast.makeText(this,if(ok)"Blocklist updated (${Blocklist.downloaded().size} domains)" else "Update failed; check internet",Toast.LENGTH_LONG).show()}
        }.start()
    }
    private fun updateStatus(){
        val active=Prefs.enabled(this);status.text=if(active)"● Protection enabled" else "○ Protection is off"
        status.setTextColor(if(active)0xFF087B53.toInt()else 0xFF8A4141.toInt())
        stats.text="Blocked requests: ${Prefs.blocked(this)}    Allowed requests: ${Prefs.allowed(this)}"
    }
}
