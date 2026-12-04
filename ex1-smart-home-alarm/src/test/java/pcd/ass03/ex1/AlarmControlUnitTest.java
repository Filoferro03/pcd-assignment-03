package pcd.ass03.ex1;

import org.apache.pekko.actor.testkit.typed.javadsl.ActorTestKit;
import org.apache.pekko.actor.testkit.typed.javadsl.ManualTime;
import org.apache.pekko.actor.testkit.typed.javadsl.TestProbe;
import org.apache.pekko.actor.typed.ActorRef;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import pcd.ass03.ex1.actors.AlarmControlUnit;
import pcd.ass03.ex1.actors.AlarmControlUnit.StateName;
import pcd.ass03.ex1.actors.SirenActor;
import pcd.ass03.ex1.model.SensorType;
import pcd.ass03.ex1.model.Zone;

import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlarmControlUnitTest {

    private static final String VALID_PIN = "1234";
    private static final String WRONG_PIN = "9999";
    private static final Duration EXIT_DELAY = Duration.ofSeconds(20);
    private static final Duration ENTRY_DELAY = Duration.ofSeconds(10);

    private static ActorTestKit testKit;
    private static ManualTime manualTime;

    @BeforeAll
    static void setUp() {
        testKit = ActorTestKit.create(ManualTime.config());
        manualTime = ManualTime.get(testKit.system());
    }

    @AfterAll
    static void tearDown() {
        testKit.shutdownTestKit();
    }

    private AlarmControlUnit.StateInfo queryState(
            ActorRef<AlarmControlUnit.Command> controlUnit,
            TestProbe<AlarmControlUnit.StateInfo> stateProbe
    ) {
        controlUnit.tell(new AlarmControlUnit.GetState(stateProbe.getRef()));
        return stateProbe.receiveMessage();
    }

    @Test
    void testInitialStateInvalidPinAndIgnoredSensors() {
        TestProbe<SirenActor.Command> sirenProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.Response> responseProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.StateInfo> stateProbe = testKit.createTestProbe();

        ActorRef<AlarmControlUnit.Command> controlUnit = testKit.spawn(
                AlarmControlUnit.create(VALID_PIN, EXIT_DELAY, ENTRY_DELAY, sirenProbe.getRef())
        );

        assertEquals(StateName.DISARMED, queryState(controlUnit, stateProbe).state());

        controlUnit.tell(new AlarmControlUnit.Arm(WRONG_PIN, Set.of(Zone.values()), responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.InvalidPin.class);
        assertEquals(StateName.DISARMED, queryState(controlUnit, stateProbe).state());

        controlUnit.tell(new AlarmControlUnit.SensorTriggered("front-door", SensorType.DOOR_WINDOW, Zone.PERIMETER));
        assertEquals(StateName.DISARMED, queryState(controlUnit, stateProbe).state());
        sirenProbe.expectNoMessage();
    }

    @Test
    void testCancelArmingDuringExitDelayCancelsTimer() {
        TestProbe<SirenActor.Command> sirenProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.Response> responseProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.StateInfo> stateProbe = testKit.createTestProbe();

        ActorRef<AlarmControlUnit.Command> controlUnit = testKit.spawn(
                AlarmControlUnit.create(VALID_PIN, EXIT_DELAY, ENTRY_DELAY, sirenProbe.getRef())
        );

        controlUnit.tell(new AlarmControlUnit.Arm(VALID_PIN, Set.of(Zone.values()), responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.CommandAccepted.class);
        assertEquals(StateName.EXIT_DELAY, queryState(controlUnit, stateProbe).state());

        controlUnit.tell(new AlarmControlUnit.SensorTriggered("front-door", SensorType.DOOR_WINDOW, Zone.PERIMETER));
        assertEquals(StateName.EXIT_DELAY, queryState(controlUnit, stateProbe).state());

        manualTime.timePasses(Duration.ofSeconds(10));
        controlUnit.tell(new AlarmControlUnit.Disarm(VALID_PIN, responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.CommandAccepted.class);
        assertEquals(StateName.DISARMED, queryState(controlUnit, stateProbe).state());

        manualTime.timePasses(EXIT_DELAY);
        assertEquals(StateName.DISARMED, queryState(controlUnit, stateProbe).state());
        sirenProbe.expectNoMessage();
    }

    @Test
    void testFullArmingIntrusionAlarmAndDisarmFlow() {
        TestProbe<SirenActor.Command> sirenProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.Response> responseProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.StateInfo> stateProbe = testKit.createTestProbe();

        ActorRef<AlarmControlUnit.Command> controlUnit = testKit.spawn(
                AlarmControlUnit.create(VALID_PIN, EXIT_DELAY, ENTRY_DELAY, sirenProbe.getRef())
        );

        controlUnit.tell(new AlarmControlUnit.Arm(VALID_PIN, Set.of(Zone.values()), responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.CommandAccepted.class);

        manualTime.timePasses(EXIT_DELAY);
        AlarmControlUnit.StateInfo armedState = queryState(controlUnit, stateProbe);
        assertEquals(StateName.ARMED, armedState.state());
        assertEquals(Set.of(Zone.values()), armedState.activeZones());

        controlUnit.tell(new AlarmControlUnit.SensorTriggered("living-motion", SensorType.MOTION, Zone.LIVING_AREA));
        assertEquals(StateName.ENTRY_DELAY, queryState(controlUnit, stateProbe).state());

        manualTime.timePasses(ENTRY_DELAY);
        SirenActor.Activate activateMsg = sirenProbe.expectMessageClass(SirenActor.Activate.class);
        assertTrue(activateMsg.reason().contains("living-motion"));
        assertEquals(StateName.ALARM, queryState(controlUnit, stateProbe).state());

        controlUnit.tell(new AlarmControlUnit.Disarm(WRONG_PIN, responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.InvalidPin.class);
        assertEquals(StateName.ALARM, queryState(controlUnit, stateProbe).state());
        sirenProbe.expectNoMessage();

        controlUnit.tell(new AlarmControlUnit.Disarm(VALID_PIN, responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.CommandAccepted.class);
        sirenProbe.expectMessage(new SirenActor.Deactivate());
        assertEquals(StateName.DISARMED, queryState(controlUnit, stateProbe).state());
    }

    @Test
    void testDisarmInTimeDuringEntryDelayPreventsAlarm() {
        TestProbe<SirenActor.Command> sirenProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.Response> responseProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.StateInfo> stateProbe = testKit.createTestProbe();

        ActorRef<AlarmControlUnit.Command> controlUnit = testKit.spawn(
                AlarmControlUnit.create(VALID_PIN, EXIT_DELAY, ENTRY_DELAY, sirenProbe.getRef())
        );

        controlUnit.tell(new AlarmControlUnit.Arm(VALID_PIN, Set.of(Zone.values()), responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.CommandAccepted.class);
        manualTime.timePasses(EXIT_DELAY);
        assertEquals(StateName.ARMED, queryState(controlUnit, stateProbe).state());

        controlUnit.tell(new AlarmControlUnit.SensorTriggered("front-door", SensorType.DOOR_WINDOW, Zone.PERIMETER));
        assertEquals(StateName.ENTRY_DELAY, queryState(controlUnit, stateProbe).state());

        manualTime.timePasses(Duration.ofSeconds(5));
        controlUnit.tell(new AlarmControlUnit.Disarm(VALID_PIN, responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.CommandAccepted.class);
        assertEquals(StateName.DISARMED, queryState(controlUnit, stateProbe).state());

        manualTime.expectNoMessageFor(ENTRY_DELAY, sirenProbe);
        assertEquals(StateName.DISARMED, queryState(controlUnit, stateProbe).state());
    }

    @Test
    void testPartialArmingNightModeIgnoresInactiveZones() {
        TestProbe<SirenActor.Command> sirenProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.Response> responseProbe = testKit.createTestProbe();
        TestProbe<AlarmControlUnit.StateInfo> stateProbe = testKit.createTestProbe();

        ActorRef<AlarmControlUnit.Command> controlUnit = testKit.spawn(
                AlarmControlUnit.create(VALID_PIN, EXIT_DELAY, ENTRY_DELAY, sirenProbe.getRef())
        );

        Set<Zone> nightZones = Set.of(Zone.PERIMETER, Zone.LIVING_AREA);
        controlUnit.tell(new AlarmControlUnit.Arm(VALID_PIN, nightZones, responseProbe.getRef()));
        responseProbe.expectMessageClass(AlarmControlUnit.CommandAccepted.class);
        manualTime.timePasses(EXIT_DELAY);

        AlarmControlUnit.StateInfo state = queryState(controlUnit, stateProbe);
        assertEquals(StateName.ARMED, state.state());
        assertEquals(nightZones, state.activeZones());

        controlUnit.tell(new AlarmControlUnit.SensorTriggered("bedroom-motion", SensorType.MOTION, Zone.SLEEPING_AREA));
        assertEquals(StateName.ARMED, queryState(controlUnit, stateProbe).state());
        manualTime.expectNoMessageFor(ENTRY_DELAY, sirenProbe);

        controlUnit.tell(new AlarmControlUnit.SensorTriggered("back-window", SensorType.DOOR_WINDOW, Zone.PERIMETER));
        assertEquals(StateName.ENTRY_DELAY, queryState(controlUnit, stateProbe).state());

        controlUnit.tell(new AlarmControlUnit.SensorTriggered("living-motion", SensorType.MOTION, Zone.LIVING_AREA));
        assertEquals(StateName.ENTRY_DELAY, queryState(controlUnit, stateProbe).state());

        manualTime.timePasses(ENTRY_DELAY);
        sirenProbe.expectMessageClass(SirenActor.Activate.class);
        assertEquals(StateName.ALARM, queryState(controlUnit, stateProbe).state());
    }
}