use reqwest::{header, Client, Response};
use serde::{de::DeserializeOwned, Deserialize};
use serde_json::Value;
use std::path::PathBuf;
use url::Url;

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync>>;

pub struct Api {
    client: Client,
    server: Url,
    credentials: PathBuf,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Thread {
    pub id: String,
    pub name: Option<String>,
    pub project_id: String,
}

#[derive(Deserialize)]
pub struct Page<T> {
    pub content: Vec<T>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Waiting {
    pub status: String,
    pub thread_id: String,
    pub turn_id: Option<String>,
    pub resume_token: Option<String>,
    #[serde(default)]
    pub pending_calls: Vec<Call>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Call {
    pub id: String,
    pub name: String,
    pub arguments: String,
    pub requires_approval: Option<bool>,
    /// SERVER: Gendox runs it once the user allows it. Otherwise this client answers it.
    pub execution: Option<String>,
}

/// A model an agent can answer with. `name` is what the API takes, `model` what people know it by.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Model {
    pub name: String,
    pub model: Option<String>,
    ai_model_type: Option<Named>,
    ai_model_provider: Option<Named>,
}

#[derive(Deserialize)]
struct Named {
    name: Option<String>,
}

impl Model {
    pub fn label(&self) -> &str {
        self.model.as_deref().unwrap_or(&self.name)
    }

    pub fn provider(&self) -> &str {
        self.ai_model_provider
            .as_ref()
            .and_then(|provider| provider.name.as_deref())
            .unwrap_or_default()
    }

    pub fn answers(&self) -> bool {
        self.ai_model_type
            .as_ref()
            .and_then(|kind| kind.name.as_deref())
            == Some("COMPLETION_MODEL")
    }
}

pub struct Stream {
    response: Response,
    buffer: Vec<u8>,
    read: usize,
    event: String,
    data: Vec<u8>,
}

impl Api {
    pub fn new(client: Client, server: Url, credentials: PathBuf) -> Self {
        Self {
            client,
            server,
            credentials,
        }
    }

    async fn token(&self) -> Result<String> {
        crate::auth::token(&self.client, &self.server, &self.credentials).await
    }

    pub async fn get<T: DeserializeOwned>(&self, path: &str, query: &[(&str, &str)]) -> Result<T> {
        Ok(check(
            self.client
                .get(self.server.join(path)?)
                .query(query)
                .bearer_auth(self.token().await?)
                .send()
                .await?,
        )
        .await?
        .json()
        .await?)
    }

    pub async fn put(&self, path: &str, data: &Value) -> Result<()> {
        check(
            self.client
                .put(self.server.join(path)?)
                .bearer_auth(self.token().await?)
                .json(data)
                .send()
                .await?,
        )
        .await?;
        Ok(())
    }

    /// The web app beside this API, from the public client config; None when the server does not say.
    pub async fn web_app_url(&self) -> Result<Option<Url>> {
        let config: Value = check(
            self.client
                .get(self.server.join("public/client-config")?)
                .send()
                .await?,
        )
        .await?
        .json()
        .await?;
        Ok(config["webAppUrl"]
            .as_str()
            .and_then(|url| Url::parse(url).ok())
            .filter(|url| matches!(url.scheme(), "https" | "http")))
    }

    pub async fn status(&self, thread: &str, resume_token: Option<&str>) -> Result<Waiting> {
        let mut request = self
            .client
            .get(
                self.server
                    .join(&format!("threads/{thread}/completion-status"))?,
            )
            .bearer_auth(self.token().await?);
        if let Some(token) = resume_token {
            request = request.header("X-Gendox-Completion-Token", token);
        }
        Ok(check(request.send().await?).await?.json().await?)
    }

    pub async fn completion(
        &self,
        project: &str,
        data: &Value,
        resume_token: Option<&str>,
    ) -> Result<Option<Stream>> {
        let mut request = self
            .client
            .post(self.server.join("messages/completions")?)
            .query(&[("projectId", project)])
            .bearer_auth(self.token().await?)
            .json(data);
        if let Some(token) = resume_token {
            request = request.header("X-Gendox-Completion-Token", token);
        }
        let response = check(request.send().await?).await?;
        if response.status() == reqwest::StatusCode::ACCEPTED {
            return Ok(None);
        }
        if !response
            .headers()
            .get(header::CONTENT_TYPE)
            .and_then(|value| value.to_str().ok())
            .is_some_and(|value| value.starts_with("text/event-stream"))
        {
            return Err("The API returned an unexpected completion response".into());
        }
        Ok(Some(Stream {
            response,
            buffer: Vec::new(),
            read: 0,
            event: String::new(),
            data: Vec::new(),
        }))
    }
}

pub async fn check(response: Response) -> Result<Response> {
    if response.status().is_success() {
        return Ok(response);
    }
    let status = response.status();
    let details = response.json::<Value>().await.ok().and_then(|value| {
        value
            .get("message")
            .or_else(|| value.get("detail"))
            .and_then(Value::as_str)
            .map(str::to_owned)
    });
    Err(match details {
        Some(message) => format!("Server returned {status}: {message}"),
        None => format!("Server returned {status}"),
    }
    .into())
}

impl Stream {
    pub async fn next(&mut self) -> Result<Option<(String, Value)>> {
        loop {
            if let Some(end) = self.buffer[self.read..]
                .iter()
                .position(|byte| *byte == b'\n')
            {
                let end = self.read + end;
                let line = &self.buffer[self.read..end];
                self.read = end + 1;
                let line = line.strip_suffix(b"\r").unwrap_or(line);
                if line.is_empty() {
                    if !self.data.is_empty() {
                        let name = std::mem::take(&mut self.event);
                        let data = std::mem::take(&mut self.data);
                        return Ok(Some((name, serde_json::from_slice(&data)?)));
                    }
                    self.event.clear();
                } else if let Some(event) = line.strip_prefix(b"event:") {
                    self.event = std::str::from_utf8(event)?.trim().to_owned();
                } else if let Some(data) = line.strip_prefix(b"data:") {
                    if !self.data.is_empty() {
                        self.data.push(b'\n');
                    }
                    self.data
                        .extend_from_slice(data.strip_prefix(b" ").unwrap_or(data));
                }
                continue;
            }
            self.buffer.drain(..self.read);
            self.read = 0;
            let Some(chunk) = self.response.chunk().await? else {
                return Ok(None);
            };
            self.buffer.extend_from_slice(&chunk);
            if self.buffer.len() + self.data.len() > 16 * 1024 * 1024 {
                return Err("Completion event exceeded the client size limit".into());
            }
        }
    }
}
