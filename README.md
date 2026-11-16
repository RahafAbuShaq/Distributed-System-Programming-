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
