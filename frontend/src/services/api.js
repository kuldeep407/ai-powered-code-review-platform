import axios from 'axios';

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080/api';

const api = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json',
  },
  timeout: 30000,
});

// Request interceptor: attach JWT token if present
api.interceptors.request.use(
  (config) => {
    const token = localStorage.getItem('token');
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => Promise.reject(error)
);

// Response interceptor: handle 401 unauthorized and normalize error payloads
api.interceptors.response.use(
  (response) => response.data,
  (error) => {
    if (error.response && error.response.status === 401) {
      localStorage.removeItem('token');
      localStorage.removeItem('user');
      if (window.location.pathname !== '/login' && window.location.pathname !== '/register') {
        window.location.href = '/login';
      }
    }

    if (error.response?.data) {
      const payload = error.response.data;
      return Promise.reject({
        ...payload,
        statusCode: payload.statusCode || error.response.status,
        errorCode: payload.data?.errorCode,
        retryAfterSeconds: payload.data?.retryAfterSeconds,
        message: payload.message || 'Request failed',
      });
    }

    if (error.code === 'ECONNABORTED') {
      return Promise.reject({
        statusCode: 504,
        errorCode: 'CLIENT_TIMEOUT',
        message: 'The request timed out while waiting for the server. Please try again.',
      });
    }

    return Promise.reject({
      statusCode: 0,
      errorCode: 'NETWORK_ERROR',
      message: error.message || 'Unable to reach the backend server.',
    });
  }
);

export default api;
