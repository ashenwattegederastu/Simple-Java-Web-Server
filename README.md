# Simple Java Web Server

A self-contained Java HTTP server that handles file uploads and serves static content. No external libraries or frameworks (Spring, Tomcat, etc.) are used.

## Features

- **Port**: 8080
- **Concurrency**: Multithreaded client handling
- **File Upload**: Supports `multipart/form-data` uploads to `uploads/`
- **Static Files**: Serves `index.html`, CSS, and uploaded files
- **Styling**: simulated Tailwind v4 CSS variables with Dark/Light mode
- **Zero Dependencies**: Only Standard Java Library (JDK 8+)

## Project Structure

```
SimpleWebServer/
├── src/
│   └── SimpleWebServer.java  # Main Server Code
├── uploads/                  # Storage for uploaded files
├── index.html                # Frontend interface
├── tailwind.css              # Styles
└── README.md                 # This file
```

## How to Run in IntelliJ IDEA

1. **Open the Project**: Open the `SimpleWebServer` folder in IntelliJ.
2. **Mark Source Directory**:
   - Right-click on `src/`.
   - Select **Mark Directory as** -> **Sources Root**.
3. **Compile**:
   - Make sure an SDK is selected (File -> Project Structure -> Project -> SDK).
   - Build the project (Build -> Build Project).
4. **Run**:
   - Right-click `SimpleWebServer.java` inside `src/`.
   - Select **Run 'SimpleWebServer.main()'**.

## Usage

1. Open your browser to [http://localhost:8080](http://localhost:8080).
2. You will see the file upload form.
3. Select a file and click **Upload**.
4. The file will be saved to the `uploads/` directory on the server.
5. The page will reload (or you can navigate back) and the new file will appear in the list.
6. Click the Theme toggle (◑) to switch between Light and Dark mode.

## Implementation Details

- **ServerSocket**: Listens for incoming TCP connections.
- **ThreadPool**: Handles multiple clients simultaneously.
- **Request Parsing**: Manually parses HTTP methods (GET, POST) and Headers.
- **Multipart Parsing**: Reads the raw input stream to extract file content using boundaries.
