package com.example.pims

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.content.Intent
import android.widget.ImageButton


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

        btnModify.setOnClickListener {
            showEditDialog(record)
        }

        //长按弹出删除选项
        view.setOnLongClickListener {
            showDeleteConfirmDialog(position)
            true
        }

        return view
    }


    private fun showDeleteConfirmDialog(position: Int) {
        androidx.appcompat.app.AlertDialog.Builder(context)
            .setTitle("提示")
            .setMessage("确定要删除这条打卡记录吗？")
            .setPositiveButton("删除") { _, _ ->
                list.removeAt(position)
                notifyDataSetChanged()
                (context as MainActivity).onDataChanged()
                Toast.makeText(context, "记录已删除", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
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
            hint = "时间 (HH:mm:ss)"
            // 设置为时间输入模式，方便调出数字键盘
            inputType = android.text.InputType.TYPE_CLASS_DATETIME or android.text.InputType.TYPE_DATETIME_VARIATION_TIME
        }

        val inputSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, arrayOf("上班", "下班"))
            setSelection(if (record.action == "上班") 0 else 1)
        }

        layout.addView(inputTime)
        layout.addView(inputSpinner)
        builder.setView(layout)

        // 重写确定按钮，防止输入错误时对话框直接关闭
        val dialog = builder.setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .create()

        dialog.setOnShowListener {
            val btnOk = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            btnOk.setOnClickListener {
                var rawText = inputTime.text.toString().trim().replace("：", ":") // 先统一替换中文冒号

                // 自动补全逻辑：如果用户只输了 HH:mm，自动补上 :00
                if (rawText.matches(Regex("^\\d{1,2}:\\d{1,2}$"))) {
                    rawText += ":00"
                }

                // 正则校验：HH:mm:ss (小时0-23, 分钟0-59, 秒0-59)
                val timeRegex = Regex("^([01]?\\d|2[0-3]):[0-5]?\\d:[0-5]?\\d$")

                if (rawText.matches(timeRegex)) {
                    // 格式化处理：确保是标准的 00:00:00 格式 (补齐前导0)
                    val parts = rawText.split(":")
                    val formattedTime = String.format("%02d:%02d:%02d",
                        parts[0].toInt(), parts[1].toInt(), parts[2].toInt())

                    record.time = formattedTime
                    record.action = inputSpinner.selectedItem.toString()

                    notifyDataSetChanged()
                    (context as MainActivity).onDataChanged()
                    dialog.dismiss()
                } else {
                    // 格式错误提示
                    inputTime.error = "请输入正确的格式 (如 08:30:00)"
                    Toast.makeText(context, "时间格式不正确，请检查", Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }
}


class MainActivity : AppCompatActivity() {

    data class PunchRecord(
        var time: String,
        var action: String,
        var isEditable: Boolean = false
    )

    private val recordList = mutableListOf<PunchRecord>()
    private lateinit var adapter: PunchAdapter

    // 定时器相关
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timeText: TextView
    private val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val dateKeySdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) // 用于本地存储的键

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main_ui_layout)

        val listView = findViewById<ListView>(R.id.listView)
        val btnPunch = findViewById<TextView>(R.id.InDoorButton)
        timeText = findViewById(R.id.TimeText) // 绑定显示累计时间的 TextView


        // 1. 先加载本地当天数据
        loadData()

        val btnCalendar = findViewById<ImageButton>(R.id.btnCalendar)
        btnCalendar.setOnClickListener {
            val intent = Intent(this, HistoryActivity::class.java)
            startActivity(intent)
        }

        adapter = PunchAdapter(this, recordList)
        listView.adapter = adapter

        btnPunch.setOnClickListener {
            val currentTime = sdf.format(Date())

            val nextAction = if (recordList.isEmpty()) {
                "上班"
            } else {
                if (recordList[0].action == "上班") "下班" else "上班"
            }

            val newRecord = PunchRecord(currentTime, nextAction)
            recordList.add(0, newRecord)
            adapter.notifyDataSetChanged()
            listView.setSelection(0)

            // 每次打卡后立即刷新一次时间显示
            onDataChanged()
            updateTotalWorkTime()
        }


        // 启动定时器，每秒刷新一次界面
        startTimer()

        handleNfcIntent(intent)
    }

    // 当软件已在后台，再次感应 NFC 时会触发此方法
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNfcIntent(intent)
    }

    private fun handleNfcIntent(intent: Intent) {
        // 即使是 AAR 启动，intent 也会携带 NDEF 数据
        val rawMsgs = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        if (rawMsgs != null && rawMsgs.isNotEmpty()) {
            val msg = rawMsgs[0] as NdefMessage

            // 遍历所有记录，寻找包含“上班”或“下班”内容的记录
            for (record in msg.records) {
                val payload = record.payload
                if (payload.isEmpty()) continue

                try {
                    // NDEF 文本编码解析
                    val textEncoding = if ((payload[0].toInt() and 128) == 0) "UTF-8" else "UTF-16"
                    val languageCodeLength = payload[0].toInt() and 63

                    // 确保数据长度足够防止数组越界
                    if (payload.size > languageCodeLength + 1) {
                        val nfcContent = String(
                            payload,
                            languageCodeLength + 1,
                            payload.size - languageCodeLength - 1,
                            charset(textEncoding)
                        ).trim() // trim() 掉可能存在的空格

                        if (nfcContent == "上班" || nfcContent == "下班") {
                            autoPunch(nfcContent)
                            return // 找到后立即退出循环，防止重复触发
                        }
                    }
                } catch (e: Exception) {
                    // 忽略非文本或格式不正确的记录（如 AAR 记录）
                    continue
                }
            }
        }
    }

    private fun autoPunch(action: String) {
        val currentTime = sdf.format(Date())

        // 校验：如果 NFC 是“上班”，但最后一条也是“上班”，可以提示或忽略
        if (recordList.isNotEmpty() && recordList[0].action == action) {
            Toast.makeText(this, "当前状态已是${action}，无需重复打卡", Toast.LENGTH_SHORT).show()
            return
        }

        val newRecord = PunchRecord(currentTime, action)
        recordList.add(0, newRecord)

        adapter.notifyDataSetChanged()
        onDataChanged() // 保存到本地并更新时间
        Toast.makeText(this, "NFC 自动打卡成功：$action", Toast.LENGTH_LONG).show()
    }

    private fun saveData() {
        val prefs = getSharedPreferences("PIMS_Data", MODE_PRIVATE)
        val editor = prefs.edit()
        val gson = Gson()
        val json = gson.toJson(recordList)
        val today = dateKeySdf.format(Date())

        editor.putString(today, json)
        editor.apply()

    }

    private fun loadData() {
        val prefs = getSharedPreferences("PIMS_Data", MODE_PRIVATE)
        val today = dateKeySdf.format(Date())
        val json = prefs.getString(today, null)

        if (json != null) {
            val gson = Gson()
            val type = object : TypeToken<MutableList<PunchRecord>>() {}.type
            val savedList: MutableList<PunchRecord> = gson.fromJson(json, type)
            recordList.clear()
            recordList.addAll(savedList)
        }
    }

    fun onDataChanged() {
        saveData()
        updateTotalWorkTime()
    }

    private fun startTimer() {
        handler.post(object : Runnable {
            override fun run() {
                updateTotalWorkTime()
                handler.postDelayed(this, 1000) // 每隔1秒执行一次
            }
        })
    }

    private fun updateTotalWorkTime() {
        if (recordList.isEmpty()) {
            timeText.text = "00:00:00"
            return
        }

        var totalSeconds = 0L
        val now = Date()

        // 为了方便计算，倒序遍历（从最早到最晚）

        var i = recordList.size - 1
        while (i >= 0) {
            val record = recordList[i]

            if (record.action == "上班") {
                val startTime = sdf.parse(record.time) ?: Date()
                // 设置 startTime 的日期为今天，防止跨天计算错误（简单处理）
                startTime.year = now.year
                startTime.month = now.month
                startTime.date = now.date

                // 寻找对应的“下班”
                if (i - 1 >= 0 && recordList[i - 1].action == "下班") {
                    // 已结案：计算 上班 到 下班 的差值
                    val endTime = sdf.parse(recordList[i - 1].time) ?: Date()
                    endTime.year = now.year
                    endTime.month = now.month
                    endTime.date = now.date

                    totalSeconds += (endTime.time - startTime.time) / 1000
                    i -= 2 // 跳过这一对
                } else {
                    // 未结案（当前正在上班）：计算 上班 到 现在 的差值
                    totalSeconds += (now.time - startTime.time) / 1000
                    i -= 1
                }
            } else {
                // 如果第一条就是下班（异常情况），跳过
                i -= 1
            }
        }

        // 格式化输出 hh:mm:ss
        timeText.text = formatSeconds(totalSeconds)
    }

    private fun formatSeconds(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return String.format("%02d:%02d:%02d", h, m, s)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null) // 销毁 Activity 时停止定时器防止内存泄漏
    }
}