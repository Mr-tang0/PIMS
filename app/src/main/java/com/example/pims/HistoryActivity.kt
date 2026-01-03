package com.example.pims

import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CalendarView
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.lang.reflect.Field
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class HistoryActivity: AppCompatActivity() {

    private lateinit var historyListView: ListView
    private val dateKeySdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)

        val calendarView = findViewById<CalendarView>(R.id.calendarView)
        historyListView = findViewById(R.id.historyListView)
        val selectedDateText = findViewById<TextView>(R.id.selectedDateText)



        // 默认显示今天
        val today = dateKeySdf.format(Date())
        loadHistoryForDate(today)

        calendarView.setOnDateChangeListener { _, year, month, dayOfMonth ->
            // 注意：month 从 0 开始
            val calendar = Calendar.getInstance()
            calendar.set(year, month, dayOfMonth)
            val selectedDate = dateKeySdf.format(calendar.time)

            selectedDateText.text = "日期: $selectedDate"
            loadHistoryForDate(selectedDate)
        }

        val btnBack = findViewById<ImageButton>(R.id.btnBack)
        btnBack.setOnClickListener {
            finish() // 关闭当前页面，返回上一个 Activity
        }
    }

    private fun loadHistoryForDate(dateStr: String) {
        val prefs = getSharedPreferences("PIMS_Data", MODE_PRIVATE)
        val json = prefs.getString(dateStr, null)

        val recordList = mutableListOf<String>()
        if (json != null) {
            val type = object : TypeToken<MutableList<MainActivity.PunchRecord>>() {}.type
            val data: MutableList<MainActivity.PunchRecord> = Gson().fromJson(json, type)
            data.forEach {
                recordList.add("${it.time}  -  ${it.action}")
            }
        } else {
            recordList.add("当天无打卡记录")
        }

        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, recordList)
        historyListView.adapter = adapter
    }
}