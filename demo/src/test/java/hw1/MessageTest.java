package hw1;

import static org.junit.Assert.*;

import org.junit.Test;

public class MessageTest {

    private static Message roundTrip(Message original) {
        return Message.fromJson(Message.toJson(original));
    }

    @Test
    public void newJobSurvivesJson() {
        Message m = new Message.NewJob("job-1", "jobs/job-1/input.txt",
                "https://sqs.example/ocr-client-job-1", 5);
        String json = Message.toJson(m);

        assertTrue(json.contains("\"type\":\"NEW_JOB\""));
        assertEquals(m, Message.fromJson(json));
    }

    @Test
    public void terminateSurvivesJson() {
        Message m = new Message.Terminate("job-1");
        assertEquals(m, roundTrip(m));
    }

    @Test
    public void ocrTaskKeepsJobAndTaskIds() {
        Message m = new Message.OcrTask(
                new WorkerTask("job-1", "job-1-task-3", "http://x.example/a.png"));
        Message back = roundTrip(m);

        assertEquals(m, back);
        assertEquals("job-1", ((Message.OcrTask) back).task().jobId());
    }

    @Test
    public void successResultSurvivesJson() {
        Message m = new Message.OcrResult(
                WorkerResult.success("job-1", "job-1-task-1", "http://x.example/a.png", "HELLO\n"));
        assertEquals(m, roundTrip(m));
    }

    @Test
    public void errorResultSurvivesJson() {
        Message m = new Message.OcrResult(
                WorkerResult.failure("job-2", "job-2-task-1", "http://x.example/b.png", "IOException: 404"));
        Message back = roundTrip(m);

        assertEquals(m, back);
        assertNull(((Message.OcrResult) back).result().text());
    }

    @Test
    public void jobDoneSurvivesJson() {
        Message m = new Message.JobDone("job-1", "jobs/job-1/summary.json");
        assertEquals(m, roundTrip(m));
    }

    @Test(expected = IllegalArgumentException.class)
    public void brokenJsonIsRejected() {
        Message.fromJson("this is not json");
    }

    @Test(expected = IllegalArgumentException.class)
    public void unknownTypeIsRejected() {
        Message.fromJson("{\"type\":\"HELLO\"}");
    }
    
    @Test
    public void jobRejectedSurvivesJson() {
        Message m = new Message.JobRejected("job-1");
        assertEquals(m, roundTrip(m));
    }
}