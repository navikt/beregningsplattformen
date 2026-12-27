import { z } from "zod";

export const problemSchema = z.object({ detail: z.string() });
