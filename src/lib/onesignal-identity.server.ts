const encoder = new TextEncoder();

function base64UrlEncode(bytes: Uint8Array) {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
}

function base64UrlJson(value: unknown) {
  return base64UrlEncode(encoder.encode(JSON.stringify(value)));
}

function decodePkcs8PrivateKey(pem: string) {
  const match = pem.trim().match(
    /^-----BEGIN PRIVATE KEY-----([\s\S]+)-----END PRIVATE KEY-----$/,
  );
  if (!match) throw new Error("OneSignal identity key must be a PKCS#8 PEM");
  const encoded = match[1];
  if (!encoded) throw new Error("OneSignal identity key is empty");
  const binary = atob(encoded.replace(/\s/g, ""));
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

export async function createOneSignalIdentityJwt(
  externalId: string,
  privateKeyPem: string,
  appId: string,
  nowSeconds = Math.floor(Date.now() / 1000),
) {
  if (!externalId || !appId) throw new Error("OneSignal identity claims are incomplete");
  const key = await crypto.subtle.importKey(
    "pkcs8",
    decodePkcs8PrivateKey(privateKeyPem.replace(/\\n/g, "\n")),
    { name: "ECDSA", namedCurve: "P-256" },
    false,
    ["sign"],
  );
  const encodedHeader = base64UrlJson({ alg: "ES256", typ: "JWT" });
  const encodedPayload = base64UrlJson({
    iss: appId,
    exp: nowSeconds + 600,
    identity: { external_id: externalId },
  });
  const signingInput = `${encodedHeader}.${encodedPayload}`;
  const signature = new Uint8Array(
    await crypto.subtle.sign(
      { name: "ECDSA", hash: "SHA-256" },
      key,
      encoder.encode(signingInput),
    ),
  );
  if (signature.length !== 64) throw new Error("Unexpected ES256 signature length");
  return `${signingInput}.${base64UrlEncode(signature)}`;
}
