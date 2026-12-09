package pcd.ass03.ex1.gui

import org.apache.pekko.actor.typed.{ActorRef, ActorSystem, Behavior}
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import pcd.ass03.ex1.actors.{KeypadActor, SmartHomeSystem}
import pcd.ass03.ex1.model.Zone

import java.awt.{BorderLayout, Color, Dimension, FlowLayout, Font, GridLayout}
import java.awt.event.{WindowAdapter, WindowEvent}
import javax.swing.*
import javax.swing.border.EmptyBorder
import scala.concurrent.Await
import scala.concurrent.duration.*

object AlarmGui:

  private val DefaultPin = "1234"
  private val DefaultExitDelay = 5.seconds
  private val DefaultEntryDelay = 5.seconds

  private final case class Snapshot(
                                     state: String,
                                     zones: String,
                                     sirenActive: Boolean
                                   )

  private def bridgeBehavior(
                              onSnapshot: Snapshot => Unit,
                              onEventLog: String => Unit
                            ): Behavior[String] =
    Behaviors.receiveMessage { msg =>
      SwingUtilities.invokeLater { () =>
        if msg.startsWith("[STATUS]") then
          parseSnapshot(msg).foreach(onSnapshot)
        else
          onEventLog(msg)
      }
      Behaviors.same
    }

  private def parseSnapshot(statusMsg: String): Option[Snapshot] =
    // Formato atteso: [STATUS] state=ARMED | activeZones=[...] | sirenActive=false
    val parts = statusMsg.stripPrefix("[STATUS]").split("\\|").map(_.trim)
    var stateOpt: Option[String] = None
    var zonesOpt: Option[String] = None
    var sirenOpt: Option[Boolean] = None

    parts.foreach {
      case p if p.startsWith("state=") =>
        stateOpt = Some(p.stripPrefix("state="))
      case p if p.startsWith("activeZones=") =>
        val rawZones = p.stripPrefix("activeZones=")
        val cleanZones =
          if rawZones == "[none]" then "Nessuna"
          else rawZones.stripPrefix("[").stripSuffix("]")
        zonesOpt = Some(cleanZones)
      case p if p.startsWith("sirenActive=") =>
        sirenOpt = p.stripPrefix("sirenActive=").toBooleanOption
      case _ => ()
    }

    for
      st <- stateOpt
      zn <- zonesOpt
      sr <- sirenOpt
    yield Snapshot(st, zn, sr)

  @main def runSmartHomeAlarmGui(): Unit =
    val system: ActorSystem[SmartHomeSystem.Command] =
      ActorSystem(
        SmartHomeSystem(DefaultPin, DefaultExitDelay, DefaultEntryDelay),
        "smart-home-alarm-gui-system"
      )

    SwingUtilities.invokeLater { () =>
      val frame = new JFrame("Smart Home Alarm System — Tester")
      frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE)
      frame.setMinimumSize(new Dimension(840, 600))

      val root = new JPanel(new BorderLayout(10, 10))
      root.setBorder(new EmptyBorder(12, 12, 12, 12))

      // --- 1. PANNELLO STATO IN ALTO ---
      val topPanel = new JPanel(new GridLayout(1, 3, 10, 0))

      def makeCard(initialText: String, fg: Color, bg: Color, bold: Boolean): JLabel =
        val lbl = new JLabel(initialText, SwingConstants.CENTER)
        lbl.setOpaque(true)
        lbl.setBackground(bg)
        lbl.setForeground(fg)
        lbl.setFont(new Font("SansSerif", if bold then Font.BOLD else Font.PLAIN, 14))
        lbl.setBorder(BorderFactory.createCompoundBorder(
          BorderFactory.createLineBorder(Color.GRAY),
          new EmptyBorder(10, 10, 10, 10)
        ))
        lbl

      val statusLabel = makeCard("STATO: DISARMED", Color.BLACK, new Color(215, 245, 220), bold = true)
      val zonesLabel = makeCard("Zone attive: Nessuna", Color.DARK_GRAY, new Color(248, 249, 250), bold = false)
      val sirenLabel = makeCard("Sirena: Spenta", new Color(40, 120, 50), new Color(248, 249, 250), bold = true)

      topPanel.add(statusLabel)
      topPanel.add(zonesLabel)
      topPanel.add(sirenLabel)
      root.add(topPanel, BorderLayout.NORTH)

      // --- 2. CONTROLLI AL CENTRO ---
      val centerPanel = new JPanel(new GridLayout(3, 1, 8, 8))

      val configPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6))
      configPanel.setBorder(BorderFactory.createTitledBorder("1. PIN e Zone (usate per Arm Partial)"))
      configPanel.add(new JLabel("PIN:"))
      val pinField = new JTextField(DefaultPin, 8)
      configPanel.add(pinField)

      val cbPerimeter = new JCheckBox("PERIMETER", true)
      val cbLiving = new JCheckBox("LIVING_AREA", true)
      val cbSleeping = new JCheckBox("SLEEPING_AREA", false)
      configPanel.add(cbPerimeter)
      configPanel.add(cbLiving)
      configPanel.add(cbSleeping)

      val keypadPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6))
      keypadPanel.setBorder(BorderFactory.createTitledBorder("2. Comandi Tastierino"))

      val btnArmFull = new JButton("Arm Full")
      val btnArmPartial = new JButton("Arm Partial")
      val btnNight = new JButton("Night Mode")
      val btnDisarm = new JButton("Disarm")
      val btnClearLog = new JButton("Pulisci Log")
      val btnExit = new JButton("Esci")

      keypadPanel.add(btnArmFull)
      keypadPanel.add(btnArmPartial)
      keypadPanel.add(btnNight)
      keypadPanel.add(btnDisarm)
      keypadPanel.add(btnClearLog)
      keypadPanel.add(btnExit)

      val sensorsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6))
      sensorsPanel.setBorder(BorderFactory.createTitledBorder("3. Simula Attivazione Sensori"))

      val sensorSpecs = Seq(
        ("front-door (PERIMETER)", "front-door"),
        ("back-window (PERIMETER)", "back-window"),
        ("living-motion (LIVING_AREA)", "living-motion"),
        ("bedroom-motion (SLEEPING_AREA)", "bedroom-motion")
      )

      // --- 3. LOG IN BASSO ---
      val logArea = new JTextArea(11, 60)
      logArea.setEditable(false)
      logArea.setFont(new Font("Monospaced", Font.PLAIN, 12))
      val logScroll = new JScrollPane(logArea)
      logScroll.setBorder(BorderFactory.createTitledBorder("4. Registro Eventi"))

      val appendEvent: String => Unit = msg =>
        logArea.append(s"• $msg\n")
        logArea.setCaretPosition(logArea.getDocument.getLength)

      var lastSnapshot: Option[Snapshot] = None

      val applySnapshot: Snapshot => Unit = snap =>
        if !lastSnapshot.contains(snap) then
          val prevOpt = lastSnapshot
          lastSnapshot = Some(snap)

          statusLabel.setText(s"STATO: ${snap.state}")
          val bg = snap.state match
            case "DISARMED"    => new Color(215, 245, 220)
            case "EXIT_DELAY"  => new Color(255, 243, 195)
            case "ARMED"       => new Color(210, 232, 255)
            case "ENTRY_DELAY" => new Color(255, 222, 173)
            case "ALARM"       => new Color(255, 205, 210)
            case _             => new Color(235, 235, 235)
          statusLabel.setBackground(bg)

          zonesLabel.setText(s"Zone attive: ${snap.zones}")

          if snap.sirenActive then
            sirenLabel.setText("SIRENA: ATTIVA")
            sirenLabel.setForeground(new Color(180, 25, 25))
          else
            sirenLabel.setText("Sirena: Spenta")
            sirenLabel.setForeground(new Color(40, 120, 50))

          prevOpt.foreach { prev =>
            if prev.state != snap.state then
              appendEvent(s"Transizione stato: ${prev.state} -> ${snap.state} (zone attive: ${snap.zones})")
            if prev.sirenActive != snap.sirenActive then
              appendEvent(if snap.sirenActive then "Sirena attivata" else "Sirena disattivata")
          }

      val bridgeSystem: ActorSystem[String] =
        ActorSystem(bridgeBehavior(applySnapshot, appendEvent), "gui-bridge")
      val replyRef: ActorRef[String] = bridgeSystem

      def requestStatus(): Unit =
        system ! SmartHomeSystem.Command.KeypadCmd(KeypadActor.Command.RequestStatus(Some(replyRef)))

      def sendKeypad(cmd: KeypadActor.Command): Unit =
        system ! SmartHomeSystem.Command.KeypadCmd(cmd)
        requestStatus()

      btnArmFull.addActionListener { _ =>
        cbPerimeter.setSelected(true)
        cbLiving.setSelected(true)
        cbSleeping.setSelected(true)
        val pin = pinField.getText.trim
        appendEvent(s"> Arm Full (PIN=$pin)")
        sendKeypad(KeypadActor.Command.ArmFull(pin, Some(replyRef)))
      }

      btnArmPartial.addActionListener { _ =>
        val pin = pinField.getText.trim
        val selected = Set.newBuilder[Zone]
        if cbPerimeter.isSelected then selected += Zone.PERIMETER
        if cbLiving.isSelected then selected += Zone.LIVING_AREA
        if cbSleeping.isSelected then selected += Zone.SLEEPING_AREA
        val zones = selected.result()
        appendEvent(s"> Arm Partial (PIN=$pin, zone=${zones.mkString(", ")})")
        sendKeypad(KeypadActor.Command.ArmPartial(pin, zones, Some(replyRef)))
      }

      btnNight.addActionListener { _ =>
        cbPerimeter.setSelected(true)
        cbLiving.setSelected(true)
        cbSleeping.setSelected(false)
        val pin = pinField.getText.trim
        appendEvent(s"> Night Mode (PIN=$pin)")
        sendKeypad(KeypadActor.Command.NightMode(pin, Some(replyRef)))
      }

      btnDisarm.addActionListener { _ =>
        val pin = pinField.getText.trim
        appendEvent(s"> Disarm (PIN=$pin)")
        sendKeypad(KeypadActor.Command.Disarm(pin, Some(replyRef)))
      }

      btnClearLog.addActionListener { _ =>
        logArea.setText("")
      }

      sensorSpecs.foreach { case (label, id) =>
        val btn = new JButton(label)
        btn.addActionListener { _ =>
          appendEvent(s"> Trigger sensore '$id'")
          system ! SmartHomeSystem.Command.TriggerSensor(id, Some(replyRef))
          requestStatus()
        }
        sensorsPanel.add(btn)
      }

      // Sync leggero ogni 250ms: aggiorna la barra in alto e logga solo se cambia snapshot
      val syncTimer = new javax.swing.Timer(250, _ => requestStatus())
      syncTimer.start()

      def shutdownGui(): Unit =
        syncTimer.stop()
        btnArmFull.setEnabled(false)
        btnArmPartial.setEnabled(false)
        btnNight.setEnabled(false)
        btnDisarm.setEnabled(false)
        btnExit.setEnabled(false)
        system ! SmartHomeSystem.Command.Shutdown(None)
        bridgeSystem.terminate()
        frame.dispose()
        new Thread(() => {
          Await.result(system.whenTerminated, 5.seconds)
          System.exit(0)
        }).start()

      btnExit.addActionListener(_ => shutdownGui())

      frame.addWindowListener(new WindowAdapter:
        override def windowClosing(e: WindowEvent): Unit =
          shutdownGui()
      )

      centerPanel.add(configPanel)
      centerPanel.add(keypadPanel)
      centerPanel.add(sensorsPanel)

      root.add(centerPanel, BorderLayout.CENTER)
      root.add(logScroll, BorderLayout.SOUTH)

      frame.setContentPane(root)
      frame.pack()
      frame.setLocationRelativeTo(null)
      frame.setVisible(true)

      requestStatus()
    }