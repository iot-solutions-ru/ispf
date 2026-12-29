/** Only failures at the fetch boundary and unavailable gateways permit offline viewing. */
export class ScreenTransportError extends Error {}

export async function screenResponse(pending: Promise<Response>): Promise<Response> {
  const response = await pending.catch((error: unknown) => {
    if (error instanceof TypeError) throw new ScreenTransportError(error.message, { cause: error });
    throw error;
  });
  if ([502, 503, 504].includes(response.status)) {
    throw new ScreenTransportError("HTTP " + response.status);
  }
  return response;
}
