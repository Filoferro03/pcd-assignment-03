package pcd.ass03.ex1

import org.apache.pekko.actor.testkit.typed.scaladsl.{ActorTestKit, ManualTime, TestProbe}
import org.apache.pekko.actor.typed.{ActorRef, ActorSystem}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import pcd.ass03.ex1.actors.{AlarmControlUnit, SirenActor}
import pcd.ass03.ex1.model.{SensorType, Zone}

import scala.concurrent.duration.*

class AlarmControlUnitSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll:

  private val testKit: ActorTestKit = ActorTestKit(ManualTime.config)
  private given ActorSystem[?] = testKit.system
  private val manualTime: ManualTime = ManualTime()

  private val Pin = "1234"
  private val ExitDelay = 10.seconds
  private val EntryDelay = 5.seconds

  override def afterAll(): Unit =
    testKit.shutdownTestKit()

  private def newFixture(): (
    ActorRef[AlarmControlUnit.Command],
      TestProbe[SirenActor.Command],
      TestProbe[AlarmControlUnit.Response],
      TestProbe[AlarmControlUnit.StateInfo]
    ) =
    val sirenProbe = testKit.createTestProbe[SirenActor.Command]("siren-probe")
    val respProbe = testKit.createTestProbe[AlarmControlUnit.Response]("resp-probe")
    val stateProbe = testKit.createTestProbe[AlarmControlUnit.StateInfo]("state-probe")
    val unit = testKit.spawn(
      AlarmControlUnit(Pin, ExitDelay, EntryDelay, sirenProbe.ref)
    )
    (unit, sirenProbe, respProbe, stateProbe)

  "AlarmControlUnit" should {

    "start in DISARMED state, reject invalid PIN, and ignore sensors when disarmed" in:
      val (unit, sirenProbe, respProbe, stateProbe) = newFixture()

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      val initialState = stateProbe.expectMessageType[AlarmControlUnit.StateInfo]
      initialState.state shouldBe AlarmControlUnit.AlarmState.DISARMED
      initialState.activeZones shouldBe empty
      initialState.sirenActive shouldBe false

      unit ! AlarmControlUnit.Command.Arm("wrong", Zone.values.toSet, respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandRejected]

      unit ! AlarmControlUnit.Command.SensorTriggered(
        "front-door",
        SensorType.DOOR_WINDOW,
        Zone.PERIMETER
      )
      sirenProbe.expectNoMessage(100.millis)

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.DISARMED

    "cancel arming and exit timer when disarmed during EXIT_DELAY" in:
      val (unit, sirenProbe, respProbe, stateProbe) = newFixture()

      unit ! AlarmControlUnit.Command.Arm(Pin, Zone.values.toSet, respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandAccepted]

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.EXIT_DELAY

      manualTime.timePasses(4.seconds)

      unit ! AlarmControlUnit.Command.Disarm(Pin, respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandAccepted]

      manualTime.timePasses(ExitDelay + 1.second)
      sirenProbe.expectNoMessage(100.millis)

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.DISARMED

    "complete full arming -> intrusion -> entry delay -> alarm flow and disarm only with valid PIN" in:
      val (unit, sirenProbe, respProbe, stateProbe) = newFixture()

      unit ! AlarmControlUnit.Command.Arm(Pin, Zone.values.toSet, respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandAccepted]

      manualTime.timePasses(ExitDelay)

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.ARMED

      unit ! AlarmControlUnit.Command.SensorTriggered(
        "front-door",
        SensorType.DOOR_WINDOW,
        Zone.PERIMETER
      )

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.ENTRY_DELAY

      manualTime.timePasses(EntryDelay)

      val sirenCmd = sirenProbe.expectMessageType[SirenActor.Command.Activate]
      sirenCmd.reason should include("PERIMETER")

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      val alarmState = stateProbe.expectMessageType[AlarmControlUnit.StateInfo]
      alarmState.state shouldBe AlarmControlUnit.AlarmState.ALARM
      alarmState.sirenActive shouldBe true

      unit ! AlarmControlUnit.Command.Disarm("0000", respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandRejected]
      sirenProbe.expectNoMessage(100.millis)

      unit ! AlarmControlUnit.Command.Disarm(Pin, respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandAccepted]
      sirenProbe.expectMessageType[SirenActor.Command.Deactivate]

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      val finalState = stateProbe.expectMessageType[AlarmControlUnit.StateInfo]
      finalState.state shouldBe AlarmControlUnit.AlarmState.DISARMED
      finalState.sirenActive shouldBe false

    "prevent alarm when disarmed in time during ENTRY_DELAY" in:
      val (unit, sirenProbe, respProbe, stateProbe) = newFixture()

      unit ! AlarmControlUnit.Command.Arm(Pin, Zone.values.toSet, respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandAccepted]
      manualTime.timePasses(ExitDelay)

      unit ! AlarmControlUnit.Command.SensorTriggered(
        "living-motion",
        SensorType.MOTION,
        Zone.LIVING_AREA
      )

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.ENTRY_DELAY

      manualTime.timePasses(2.seconds)
      unit ! AlarmControlUnit.Command.Disarm(Pin, respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandAccepted]

      manualTime.timePasses(EntryDelay + 1.second)
      sirenProbe.expectNoMessage(100.millis)

      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.DISARMED

    "ignore inactive zones during partial/night arming and trigger on active zones" in:
      val (unit, sirenProbe, respProbe, stateProbe) = newFixture()
      val nightZones = Set(Zone.PERIMETER, Zone.LIVING_AREA)

      unit ! AlarmControlUnit.Command.Arm(Pin, nightZones, respProbe.ref)
      respProbe.expectMessageType[AlarmControlUnit.Response.CommandAccepted]
      manualTime.timePasses(ExitDelay)

      unit ! AlarmControlUnit.Command.SensorTriggered(
        "bedroom-motion",
        SensorType.MOTION,
        Zone.SLEEPING_AREA
      )
      sirenProbe.expectNoMessage(100.millis)
      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.ARMED

      unit ! AlarmControlUnit.Command.SensorTriggered(
        "back-window",
        SensorType.DOOR_WINDOW,
        Zone.PERIMETER
      )
      unit ! AlarmControlUnit.Command.GetState(stateProbe.ref)
      stateProbe.expectMessageType[AlarmControlUnit.StateInfo].state shouldBe AlarmControlUnit.AlarmState.ENTRY_DELAY

      manualTime.timePasses(EntryDelay)
      sirenProbe.expectMessageType[SirenActor.Command.Activate]
  }