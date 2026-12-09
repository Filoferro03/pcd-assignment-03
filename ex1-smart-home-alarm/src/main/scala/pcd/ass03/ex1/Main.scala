package pcd.ass03.ex1

import org.apache.pekko.actor.typed.{ActorSystem, Behavior}
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import pcd.ass03.ex1.actors.{KeypadActor, SmartHomeSystem}
import pcd.ass03.ex1.model.Zone

import java.util.Scanner
import scala.concurrent.Await
import scala.concurrent.duration.*
import scala.util.Try

object Main:

  private val DefaultPin = "1234"
  private val DefaultExitDelay: FiniteDuration = 30.seconds
  private val DefaultEntryDelay: FiniteDuration = 10.seconds

  private def printHelp(): Unit =
    println(
      """
        |Comandi disponibili:
        |  help                              - Mostra questo elenco comandi
        |  status                            - Mostra stato corrente, zone attive e stato sirena
        |  arm-full <pin>                    - Armamento totale (tutte le zone) con ritardo di uscita
        |  arm-partial <pin> <z1,z2,...>     - Armamento parziale sulle zone indicate (es. PERIMETER,LIVING_AREA)
        |  night <pin>                       - Modalita' notturna (PERIMETER + LIVING_AREA; SLEEPING_AREA inattiva)
        |  disarm <pin>                      - Disarma il sistema / annulla timer / spegne la sirena con PIN valido
        |  trigger <sensor-id>               - Simula attivazione sensore (front-door, back-window, living-motion, bedroom-motion)
        |  quit / exit                       - Arresta in modo ordinato il sistema e termina
        |""".stripMargin
    )

  private def parseZones(raw: String): Either[String, Set[Zone]] =
    val tokens = raw.split(",").map(_.trim.toUpperCase).filter(_.nonEmpty).toSeq
    if tokens.isEmpty then Left("Nessuna zona specificata.")
    else
      val parsed = scala.collection.mutable.LinkedHashSet.empty[Zone]
      var errorMsg: Option[String] = None
      for token <- tokens if errorMsg.isEmpty do
        Try(Zone.valueOf(token)).toOption match
          case Some(z) => parsed += z
          case None =>
            val validZones = Zone.values.map(_.toString).mkString(", ")
            errorMsg = Some(s"Zona non valida '$token'. Zone disponibili: $validZones")
      errorMsg.toLeft(parsed.toSet)

  private def parseNonNegativeLong(value: String, label: String): Either[String, Long] =
    value.toLongOption match
      case Some(n) if n >= 0 => Right(n)
      case Some(n)           => Left(s"$label deve essere >= 0 (ricevuto: $n)")
      case None              => Left(s"$label non e' un numero intero valido (ricevuto: '$value')")

  @main def runSmartHomeAlarm(args: String*): Unit =
    val pinCode = if args.length >= 1 && args(0).nonEmpty then args(0) else DefaultPin

    val exitDelay =
      if args.length >= 2 then
        parseNonNegativeLong(args(1), "exitDelaySec") match
          case Right(sec) => sec.seconds
          case Left(err) =>
            System.err.println(s"Errore argomenti: $err")
            System.exit(1)
            DefaultExitDelay
      else DefaultExitDelay

    val entryDelay =
      if args.length >= 3 then
        parseNonNegativeLong(args(2), "entryDelaySec") match
          case Right(sec) => sec.seconds
          case Left(err) =>
            System.err.println(s"Errore argomenti: $err")
            System.exit(1)
            DefaultEntryDelay
      else DefaultEntryDelay

    val system: ActorSystem[SmartHomeSystem.Command] =
      ActorSystem(SmartHomeSystem(pinCode, exitDelay, entryDelay), "smart-home-alarm-system")

    val cliPrinter: ActorSystem[String] =
      ActorSystem(
        Behaviors.receiveMessage[String] { msg =>
          println(msg)
          Behaviors.same[String]
        },
        "cli-printer-system"
      )

    println(s"Smart Home Alarm System avviato (PIN='$pinCode', exitDelay=$exitDelay, entryDelay=$entryDelay).")
    printHelp()

    val scanner = new Scanner(System.in)
    var running = true

    while running && scanner.hasNextLine do
      val line = scanner.nextLine().trim
      if line.nonEmpty then
        val parts = line.split("\\s+")
        val cmd = parts(0).toLowerCase

        cmd match
          case "help" =>
            printHelp()

          case "status" =>
            system ! SmartHomeSystem.Command.KeypadCmd(
              KeypadActor.Command.RequestStatus(Some(cliPrinter))
            )

          case "arm-full" =>
            if parts.length < 2 then println("[ERRORE] Uso: arm-full <pin>")
            else
              system ! SmartHomeSystem.Command.KeypadCmd(
                KeypadActor.Command.ArmFull(parts(1), Some(cliPrinter))
              )

          case "arm-partial" =>
            if parts.length < 3 then println("[ERRORE] Uso: arm-partial <pin> <z1,z2,...>")
            else
              parseZones(parts(2)) match
                case Right(zones) =>
                  system ! SmartHomeSystem.Command.KeypadCmd(
                    KeypadActor.Command.ArmPartial(parts(1), zones, Some(cliPrinter))
                  )
                case Left(err) =>
                  println(s"[ERRORE] $err")

          case "night" =>
            if parts.length < 2 then println("[ERRORE] Uso: night <pin>")
            else
              system ! SmartHomeSystem.Command.KeypadCmd(
                KeypadActor.Command.NightMode(parts(1), Some(cliPrinter))
              )

          case "disarm" =>
            if parts.length < 2 then println("[ERRORE] Uso: disarm <pin>")
            else
              system ! SmartHomeSystem.Command.KeypadCmd(
                KeypadActor.Command.Disarm(parts(1), Some(cliPrinter))
              )

          case "trigger" =>
            if parts.length < 2 then println("[ERRORE] Uso: trigger <sensor-id>")
            else
              system ! SmartHomeSystem.Command.TriggerSensor(parts(1), Some(cliPrinter))

          case "quit" | "exit" =>
            system ! SmartHomeSystem.Command.Shutdown(Some(cliPrinter))
            running = false

          case _ =>
            println(s"[ERRORE] Comando sconosciuto '$cmd'. Digita 'help' per l'elenco comandi.")

    scanner.close()
    Await.result(system.whenTerminated, 10.seconds)
    cliPrinter.terminate()
    Await.result(cliPrinter.whenTerminated, 10.seconds)