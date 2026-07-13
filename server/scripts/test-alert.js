const { io } = require("socket.io-client");
const fs = require("fs");
const http = require("http");

// Get token
const postData = "client_id=pager-app&username=dispatcher1&password=dispatcher123&grant_type=password";
const options = {
  hostname: "keycloak",
  port: 8080,
  path: "/realms/pager/protocol/openid-connect/token",
  method: "POST",
  headers: { "Content-Type": "application/x-www-form-urlencoded", "Content-Length": Buffer.byteLength(postData) }
};

const req = http.request(options, (res) => {
  let data = "";
  res.on("data", (chunk) => data += chunk);
  res.on("end", () => {
    const tok = JSON.parse(data).access_token;
    console.log("Got dispatcher token, connecting to server...");

    const socket = io("http://app:3000", { auth: { token: tok } });

    socket.on("connect", () => {
      console.log("Connected as dispatcher1!");
      socket.emit("send_alert", { targetUserId: "duty1" });
      console.log("Alert sent to duty1!");
    });

    socket.on("clients_update", (list) => {
      console.log("Online clients:", JSON.stringify(list));
    });

    socket.on("alert_accepted", (data) => {
      console.log("Alert accepted:", JSON.stringify(data));
    });

    socket.on("alert_timeout", (data) => {
      console.log("Alert timeout:", JSON.stringify(data));
    });

    socket.on("error", (data) => {
      console.log("Error:", JSON.stringify(data));
    });

    setTimeout(() => { socket.disconnect(); process.exit(0); }, 8000);
  });
});
req.write(postData);
req.end();
