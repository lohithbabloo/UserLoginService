import axios from "axios";

const baseurl = axios.create({
  baseURL: "http://localhost:8080",
  withCredentials: true,
  headers: {
    "Content-Type": "application/json",
  },
});

baseurl.interceptors.request.use((request) => {
  const xsrfToken = document.cookie
    .split("; ")
    .find((row) => row.startsWith("XSRF-TOKEN="))
    ?.split("=")[1];
  request.headers["X-XSRF-TOKEN"] = xsrfToken;
  return request;
});
// This login UI starts OAuth; DevSync owns API session recovery. Do not refresh
// permission/CSRF failures here or call the retired GET refresh operation.

export default baseurl;
