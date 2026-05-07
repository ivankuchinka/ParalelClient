package org.example

import kotlinx.coroutines.runBlocking
import java.util.Scanner

//TIP To <b>Run</b> code, press <shortcut actionId="Run"/> or
// click the <icon src="AllIcons.Actions.Execute"/> icon in the gutter.
fun main() {
    print("Input filename: ")
    val scanner = Scanner(System.`in`)
    val filename = scanner.nextLine()
    val client = Client()
    runBlocking { client.getByFilenameParallel(filename) }
    client.closeClient()
}