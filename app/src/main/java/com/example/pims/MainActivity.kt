package com.example.pims

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.content.Intent

class PunchAdapter(
    context: Context,
    private val list: MutableList<MainActivity.PunchRecord>
) : ArrayAdapter<MainActivity.PunchRecord>(context, 0, list) {

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_punch_record, parent, false)
        val record = getItem(position) ?: return view

        val editTime = view.findViewById<EditText>(R.id.editTime)
        val spinnerAction = view.findViewById<Spinner>(R.id.spinnerAction)
        val btnModify = view.findViewById<Button>(R.id.btnModify)

        editTime.setText(record.time)
        spinnerAction.setSelection(if (record.action == "上班") 0 else 1)
        editTime.isEnabled = false
        spinnerAction.isEnabled = false

        btnModify.setOnClickListener { showEditDialog(record) }
        view.setOnLongClickListener { showDeleteConfirmDialog(position); true }

        return view
    }

    private fun showDeleteConfirmDialog(position: Int) {
        androidx.appcompat.app.AlertDialog.Builder(context)
            .setTitle("提示").setMessage("确定要删除这条打卡记录吗？")
            .setPositiveButton("删除") { _, _ ->
                list.removeAt(position)
                notifyDataSetChanged()
                (context as MainActivity).onDataChanged()
            }.setNegativeButton("取消", null).show()
    }

    @SuppressLint("DefaultLocale")
    private fun showEditDialog(record: MainActivity.PunchRecord) {
        val builder = androidx.appcompat.app.AlertDialog.Builder(context)
        builder.setTitle("修改打卡记录")
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 40, 60, 10)
        }
        val inputTime = EditText(context).apply {
            setText(record.time)
            inputType = android.text.InputType.TYPE_CLASS_DATETIME or android.text.InputType.TYPE_DATETIME_VARIATION_TIME
        }
        val inputSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, arrayOf("上班", "下班"))
            setSelection(if (record.action == "上班") 0 else 1)
        }
        layout.addView(inputTime); layout.addView(inputSpinner)
        builder.setView(layout)
        val dialog = builder.setPositiveButton("保存", null).setNegativeButton("取消", null).create()
        dialog.setOnShowListener {
            val btnOk = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            btnOk.setOnClickListener {
                val rawText = inputTime.text.toString().trim().replace("：", ":")
                if (rawText.matches(Regex("^([01]?\\d|2[0-3]):[0-5]?\\d:[0-5]?\\d$"))) {
                    record.time = rawText
                    record.action = inputSpinner.selectedItem.toString()
                    notifyDataSetChanged()
                    (context as MainActivity).onDataChanged()
                    dialog.dismiss()
                } else {
                    Toast.makeText(context, "格式错误", Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }
}

class MainActivity : AppCompatActivity() {
    data class PunchRecord(var time: String, var action: String)

    companion object {
        const val REST_START_HOUR = 12
        const val REST_START_MINUTE = 0
        const val REST_END_HOUR = 14
        const val REST_END_MINUTE = 0
        const val PREFS_NAME = "PIMS_Data"
    }

    private val recordList = mutableListOf<PunchRecord>()
    private lateinit var adapter: PunchAdapter
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timeText: TextView
    private val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val dateKeySdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    // 预约状态标志
    private var isWaitingForAutoStart = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main_ui_layout)

        timeText = findViewById(R.id.TimeText)
        val listView = findViewById<ListView>(R.id.listView)
        val btnPunch = findViewById<TextView>(R.id.InDoorButton)
        val btnCalendar = findViewById<ImageButton>(R.id.btnCalendar)

        loadData()

        // 启动检测：防止关机期间错过时间点
        checkAutoOnDuty()
        checkAutoOffDuty()

        adapter = PunchAdapter(this, recordList)
        listView.adapter = adapter

        btnPunch.setOnClickListener { handleManualPunch() }
        btnCalendar.setOnClickListener { startActivity(Intent(this, HistoryActivity::class.java)) }

        startTimer()
        handleNfcIntent(intent)
    }

    private fun handleManualPunch() {
        val nextAction = if (recordList.isEmpty() || recordList[0].action == "下班") "上班" else "下班"

        if (shouldQueuePunch(nextAction)) {
            isWaitingForAutoStart = true
            saveData()
            Toast.makeText(this, "休息中：已预约 14:00 自动上班", Toast.LENGTH_LONG).show()
            return
        }

        performActualPunch(sdf.format(Date()), nextAction)
    }

    private fun performActualPunch(time: String, action: String) {
        val newRecord = PunchRecord(time, action)
        recordList.add(0, newRecord)
        isWaitingForAutoStart = false
        adapter.notifyDataSetChanged()
        onDataChanged()
    }

    // 判断是否需要进入预约模式
    private fun shouldQueuePunch(action: String): Boolean {
        val now = Calendar.getInstance()
        val currentMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val startMin = REST_START_HOUR * 60 + REST_START_MINUTE
        val endMin = REST_END_HOUR * 60 + REST_END_MINUTE

        return action == "上班" && currentMin in startMin until endMin
    }

    private fun startTimer() {
        handler.post(object : Runnable {
            override fun run() {
                checkAutoOffDuty()
                checkAutoOnDuty()
                updateTotalWorkTime()
                handler.postDelayed(this, 1000)
            }
        })
    }

    private fun checkAutoOffDuty() {
        if (recordList.isNotEmpty() && recordList[0].action == "上班") {
            val now = Calendar.getInstance()
            val currentMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            val startMin = REST_START_HOUR * 60 + REST_START_MINUTE
            val endMin = REST_END_HOUR * 60 + REST_END_MINUTE

            if (currentMin >= startMin && currentMin < endMin) {
                val autoTime = String.format("%02d:%02d:00", REST_START_HOUR, REST_START_MINUTE)
                performActualPunch(autoTime, "下班")
                Toast.makeText(this, "休息时间到，已自动下班", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun checkAutoOnDuty() {
        if (isWaitingForAutoStart) {
            val now = Calendar.getInstance()
            val currentMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            val endMin = REST_END_HOUR * 60 + REST_END_MINUTE

            if (currentMin >= endMin) {
                val autoTime = String.format("%02d:%02d:00", REST_END_HOUR, REST_END_MINUTE)
                performActualPunch(autoTime, "上班")
                Toast.makeText(this, "14:00 已到，自动恢复上班计时", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("DefaultLocale")
    private fun updateTotalWorkTime() {
        if (recordList.isEmpty()) {
            timeText.text = "00:00:00"
            return
        }
        var totalSeconds = 0L
        val now = Date()
        var i = recordList.size - 1
        while (i >= 0) {
            val record = recordList[i]
            if (record.action == "上班") {
                val start = sdf.parse(record.time) ?: Date()
                start.year = now.year; start.month = now.month; start.date = now.date
                if (i - 1 >= 0 && recordList[i - 1].action == "下班") {
                    val end = sdf.parse(recordList[i - 1].time) ?: Date()
                    end.year = now.year; end.month = now.month; end.date = now.date
                    totalSeconds += (end.time - start.time) / 1000
                    i -= 2
                } else {
                    totalSeconds += (now.time - start.time) / 1000
                    i -= 1
                }
            } else { i -= 1 }
        }
        timeText.text = formatSeconds(totalSeconds)
    }

    private fun saveData() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val today = dateKeySdf.format(Date())
        prefs.edit().apply {
            putString(today, Gson().toJson(recordList))
            putBoolean("isWaiting_$today", isWaitingForAutoStart)
            apply()
        }
    }

    private fun loadData() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val today = dateKeySdf.format(Date())
        val json = prefs.getString(today, null)
        if (json != null) {
            val type = object : TypeToken<MutableList<PunchRecord>>() {}.type
            recordList.clear()
            recordList.addAll(Gson().fromJson(json, type))
        }
        isWaitingForAutoStart = prefs.getBoolean("isWaiting_$today", false)
        // 安全校验：如果已经处于上班状态，预约自动失效
        if (recordList.isNotEmpty() && recordList[0].action == "上班") isWaitingForAutoStart = false
    }

    fun onDataChanged() { saveData(); updateTotalWorkTime() }

    private fun handleNfcIntent(intent: Intent) {
        val rawMsgs = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        if (rawMsgs != null && rawMsgs.isNotEmpty()) {
            val msg = rawMsgs[0] as NdefMessage
            for (record in msg.records) {
                val payload = record.payload
                if (payload.isEmpty()) continue
                try {
                    val languageCodeLength = payload[0].toInt() and 63
                    val content = String(payload, languageCodeLength + 1, payload.size - languageCodeLength - 1, charset("UTF-8")).trim()
                    if (content == "上班" || content == "下班") {
                        if (recordList.isNotEmpty() && recordList[0].action == content) return
                        if (shouldQueuePunch(content)) {
                            isWaitingForAutoStart = true
                            saveData()
                            Toast.makeText(this, "NFC 预约：14:00 自动打卡", Toast.LENGTH_SHORT).show()
                        } else {
                            performActualPunch(sdf.format(Date()), content)
                        }
                        return
                    }
                } catch (e: Exception) { continue }
            }
        }
    }

    private fun formatSeconds(seconds: Long): String {
        val h = seconds / 3600; val m = (seconds % 3600) / 60; val s = seconds % 60
        return String.format("%02d:%02d:%02d", h, m, s)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleNfcIntent(intent) }
    override fun onDestroy() { super.onDestroy(); handler.removeCallbacksAndMessages(null) }
}