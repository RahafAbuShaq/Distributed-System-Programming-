# Distributed OCR System

A Java application that distributes image OCR jobs across manager and worker processes running on AWS EC2. Input image URLs are processed with Tesseract, and the results are written to an HTML file.

## Requirements

- Java 21
- Maven
- An AWS account or lab session with permission to use EC2 and S3
- An S3 bucket for the application JAR and job files
- An EC2 AMI with Tesseract installed, including the English language data (`eng.traineddata`)

## Configuration

Create a local `.env` file with the AWS settings required by the application. Do not commit this file or put credentials in this README.

```env
AWS_ACCESS_KEY_ID=your-key-id
AWS_SECRET_ACCESS_KEY=your-key
AWS_SESSION_TOKEN=your-token
OCR_BUCKET=your-bucket-name
OCR_AMI=ami-your-image-id
OCR_REGION=your-aws-region
```


## Running the Application in VS Code

1. Open the project folder in VS Code.
2. Press **Ctrl+Shift+D** to open the Run and Debug panel.
3. For a single run, select **LocalApplication** from the configuration dropdown and press **F5**.

### Concurrency Test

1. Select **LocalApplication 1** and press **F5**.
2. While it is still running, select **LocalApplication 2** and press **F5**.
3. Give the two configurations different output filenames.

### Arguments

Use this format in the launch configuration:

`cloud-test.txt output.html 2 2`

The arguments are: input file, output file, `manager-clients-n`, and `worker-files-n`.

To request termination after the job, add the fifth argument `terminate`:

`cloud-test.txt output.html 2 2 terminate`


## How the System Works

The Local Application uploads the input URL list to S3, then sends a job request through SQS to an available manager. If no manager has capacity, it starts one. The manager creates a task for each URL and starts workers according to `worker-files-n`. Workers take tasks from the shared SQS queue, download the images, run Tesseract, and send success or failure results back to the manager. Once all results for a job arrive, the manager saves a summary to S3 and notifies the Local Application, which creates the HTML output file.

A manager handles new client requests in a separate thread while it collects worker results and checks worker capacity. Each worker processes its queue tasks in its worker loop. The `manager-clients-n` argument controls when a new manager is started; `worker-files-n` controls how many URLs one worker is responsible for when the manager calculates how many workers to start.

## Failure Handling and Limitations

Image-processing exceptions are returned as failure results, so the manager can include an error description for that URL in the HTML output. SQS tasks use a 300-second visibility timeout. If a worker receives a task but fails before sending its result, the task can become available again. After three deliveries, the worker reports a failure result rather than retrying the task forever.

If the Local Application detects that its manager has disappeared or rejected the job, it tries another manager, up to three manager attempts. Job tracking is held in the manager's memory, so a manager crash can lose results it had already collected; the Local Application may have to retry the job.

## Concurrency and Termination

We tested two Local Application runs at the same time using different output filenames. Both completed and produced their own output files.  

When the optional `terminate` argument is supplied, the Local Application sends a termination request to the manager that handled that job. That manager stops accepting new requests, waits for its active jobs to finish, terminates its own workers, deletes its queues, and exits. This request applies to that manager; it does not terminate other managers.

## Scalability and AWS Limits

The manager starts workers based on the number of pending tasks and `worker-files-n`, and checks worker capacity periodically. The launcher limits the deployment to 19 EC2 instances across the account, including managers and workers, to stay within the assignment's AWS limit. This implementation was tested within that limit; it was not tested with millions of clients. Handling that scale would require more AWS capacity and additional scaling and coordination beyond this lab setup.

## Test Run and Measurements

- Input file: `cloud-test.txt` (24 URLs)
- Output file: `output.html`
- Manager AMI ID: ami-00fe96c2885e5168e
- Manager instance type: t2.micro
- Worker instance type: t2.micro
- Region: us-east-1
- `manager-clients-n`: 2
- `worker-files-n`: 2
- Run time: 138S
- Result: 12 successful OCR results and 12 error rows

The included run for `cloud-test.txt` has 24 result entries: 12 OCR results and 12 error rows. 